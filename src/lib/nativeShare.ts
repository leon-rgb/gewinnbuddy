import { Capacitor, registerPlugin } from '@capacitor/core';
import type { PluginListenerHandle } from '@capacitor/core';

export interface IncomingSharePayload {
  hasShare: boolean;
  text: string;
  images: string[];
}

interface ShareReceiverPlugin {
  consumePendingShare(): Promise<IncomingSharePayload>;
  openInstagram(options: { url?: string; handle?: string }): Promise<void>;
  addListener(
    eventName: 'shareReceived',
    listenerFunc: (payload: IncomingSharePayload) => void,
  ): Promise<PluginListenerHandle>;
}

const ShareReceiver = registerPlugin<ShareReceiverPlugin>('ShareReceiver');

export function isNativeAndroid(): boolean {
  return Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android';
}

export async function consumeNativePendingShare(): Promise<IncomingSharePayload | null> {
  if (!isNativeAndroid()) return null;
  try {
    const payload = await ShareReceiver.consumePendingShare();
    if (payload?.hasShare) return payload;
  } catch {
    // Ignore when running outside native shell
  }
  return null;
}

export async function subscribeNativeShares(
  onShare: (payload: IncomingSharePayload) => void,
): Promise<(() => void) | null> {
  if (!isNativeAndroid()) return null;
  try {
    const handle = await ShareReceiver.addListener('shareReceived', onShare);
    return () => {
      void handle.remove();
    };
  } catch {
    return null;
  }
}

export async function consumePwaPendingShare(): Promise<{
  text: string;
  imageBlobs: Blob[];
} | null> {
  if (typeof window === 'undefined' || !('caches' in window)) return null;
  const params = new URLSearchParams(window.location.search);
  if (params.get('shared') !== '1') return null;

  try {
    const cache = await caches.open('gewinnbuddy-share-v1');
    const metaResp = await cache.match('./__shared_meta__');
    if (!metaResp) return null;

    const meta = (await metaResp.json()) as {
      title?: string;
      text?: string;
      url?: string;
      imageCount?: number;
    };

    const imageBlobs: Blob[] = [];
    const count = Math.min(3, meta.imageCount ?? 0);
    for (let i = 0; i < count; i += 1) {
      const imgResp = await cache.match(`./__shared_img_${i}__`);
      if (imgResp) {
        imageBlobs.push(await imgResp.blob());
      }
    }

    const keys = await cache.keys();
    await Promise.all(keys.map((req) => cache.delete(req)));

    const cleanUrl = new URL(window.location.href);
    cleanUrl.searchParams.delete('shared');
    window.history.replaceState({}, '', cleanUrl.toString());

    const parts = [meta.title, meta.text, meta.url]
      .map((s) => (s ?? '').trim())
      .filter(Boolean);

    return {
      text: parts.join('\n'),
      imageBlobs,
    };
  } catch {
    return null;
  }
}

export async function openInstagramTarget(options: {
  url?: string;
  handle?: string;
}): Promise<void> {
  const cleanUrl = options.url?.trim();
  const cleanHandle = options.handle?.replace(/^@+/, '').trim();

  if (isNativeAndroid()) {
    try {
      await ShareReceiver.openInstagram({
        url: cleanUrl,
        handle: cleanHandle,
      });
      return;
    } catch {
      // Fallback to browser target below
    }
  }

  const targetUrl =
    cleanUrl ||
    (cleanHandle
      ? `https://www.instagram.com/${encodeURIComponent(cleanHandle)}/`
      : 'https://www.instagram.com/');

  window.open(targetUrl, '_blank', 'noopener,noreferrer');
}

export async function copyToClipboard(text: string): Promise<boolean> {
  if (!text) return false;
  try {
    if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function') {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch {
    // Fallback below
  }

  try {
    const textarea = document.createElement('textarea');
    textarea.value = text;
    textarea.setAttribute('readonly', '');
    textarea.style.position = 'fixed';
    textarea.style.top = '-9999px';
    document.body.appendChild(textarea);
    textarea.select();
    const ok = document.execCommand('copy');
    document.body.removeChild(textarea);
    return ok;
  } catch {
    return false;
  }
}
