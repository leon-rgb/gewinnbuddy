import { Capacitor, registerPlugin } from '@capacitor/core';
import type { PluginListenerHandle } from '@capacitor/core';
import type {
  AppSettings,
  FriendAccount,
  GiveawayAnalysis,
  ParticipationEntry,
  UploadedImage,
  UserProfile,
} from '../types';
import { createId } from './storage';

export interface IncomingSharePayload {
  hasShare: boolean;
  text: string;
  images: string[];
}

export interface OverlayStatus {
  supported: boolean;
  canDrawOverlays: boolean;
  isRunning: boolean;
  accessibilityEnabled: boolean;
}

export interface OverlayPendingParticipation {
  entry: ParticipationEntry;
  taggedFriendIds: string[];
  dmFriendIds: string[];
}

export interface OverlayUpdatesPayload {
  participations: OverlayPendingParticipation[];
  openInApp: {
    images: string[];
    analysis: GiveawayAnalysis | null;
  } | null;
  isRunning: boolean;
  canDrawOverlays: boolean;
  accessibilityEnabled: boolean;
}

export interface NativeGeminiHttpResult {
  status: number;
  body: string;
  networkError: string;
}

interface ShareReceiverPlugin {
  consumePendingShare(): Promise<IncomingSharePayload>;
  openInstagram(options: { url?: string; handle?: string }): Promise<void>;
  getOverlayStatus(): Promise<OverlayStatus>;
  requestOverlayPermission(): Promise<{ canDrawOverlays: boolean }>;
  requestAccessibilityPermission(): Promise<{ accessibilityEnabled: boolean }>;
  openAppDetailsSettings(): Promise<void>;
  syncOverlayState(options: {
    apiKey: string;
    geminiModel: string;
    maxPerHour: number;
    autoSubmitActions: boolean;
    profile: UserProfile;
    friends: FriendAccount[];
    history: ParticipationEntry[];
  }): Promise<void>;
  startOverlayAssist(): Promise<{ started: boolean; reason?: string }>;
  stopOverlayAssist(): Promise<{ stopped: boolean }>;
  consumeOverlayUpdates(): Promise<OverlayUpdatesPayload>;
  geminiHttpRequest(options: {
    method: 'GET' | 'POST';
    path: string;
    apiKey: string;
    body?: string;
  }): Promise<NativeGeminiHttpResult>;
  addListener(
    eventName: 'shareReceived',
    listenerFunc: (payload: IncomingSharePayload) => void,
  ): Promise<PluginListenerHandle>;
  addListener(
    eventName: 'appResumed',
    listenerFunc: () => void,
  ): Promise<PluginListenerHandle>;
}

const ShareReceiver = registerPlugin<ShareReceiverPlugin>('ShareReceiver');

export function isNativeAndroid(): boolean {
  return Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android';
}

export async function nativeGeminiHttpRequest(options: {
  method: 'GET' | 'POST';
  path: string;
  apiKey: string;
  body?: string;
}): Promise<NativeGeminiHttpResult | null> {
  if (!isNativeAndroid()) return null;
  try {
    return await ShareReceiver.geminiHttpRequest(options);
  } catch {
    return null;
  }
}

export function canBrowserDisplayCapture(): boolean {
  return (
    typeof navigator !== 'undefined' &&
    Boolean(navigator.mediaDevices && typeof navigator.mediaDevices.getDisplayMedia === 'function')
  );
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

export async function subscribeAppResumed(onResume: () => void): Promise<(() => void) | null> {
  if (!isNativeAndroid()) return null;
  try {
    const handle = await ShareReceiver.addListener('appResumed', onResume);
    return () => {
      void handle.remove();
    };
  } catch {
    return null;
  }
}

export async function getNativeOverlayStatus(): Promise<OverlayStatus> {
  if (!isNativeAndroid()) {
    return {
      supported: false,
      canDrawOverlays: false,
      isRunning: false,
      accessibilityEnabled: false,
    };
  }
  try {
    return await ShareReceiver.getOverlayStatus();
  } catch {
    return {
      supported: false,
      canDrawOverlays: false,
      isRunning: false,
      accessibilityEnabled: false,
    };
  }
}

export async function requestNativeOverlayPermission(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShareReceiver.requestOverlayPermission();
    return Boolean(res.canDrawOverlays);
  } catch {
    return false;
  }
}

export async function requestNativeAccessibilityPermission(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShareReceiver.requestAccessibilityPermission();
    return Boolean(res.accessibilityEnabled);
  } catch {
    return false;
  }
}

export async function openNativeAppDetailsSettings(): Promise<void> {
  if (!isNativeAndroid()) return;
  try {
    await ShareReceiver.openAppDetailsSettings();
  } catch {
    // Ignore when running outside native Android shell
  }
}

export async function syncNativeOverlayState(params: {
  settings: AppSettings;
  profile: UserProfile;
  friends: FriendAccount[];
  history: ParticipationEntry[];
}): Promise<void> {
  if (!isNativeAndroid()) return;
  try {
    await ShareReceiver.syncOverlayState({
      apiKey: params.settings.geminiApiKey,
      geminiModel: params.settings.geminiModel,
      maxPerHour: params.settings.maxPerHour,
      autoSubmitActions: params.settings.autoSubmitActions,
      profile: params.profile,
      friends: params.friends,
      history: params.history,
    });
  } catch {
    // Ignore when running outside native Android shell
  }
}

export async function startNativeOverlayAssist(): Promise<{ started: boolean; reason?: string }> {
  if (!isNativeAndroid()) {
    return { started: false, reason: 'unsupported' };
  }
  try {
    return await ShareReceiver.startOverlayAssist();
  } catch {
    return { started: false, reason: 'error' };
  }
}

export async function stopNativeOverlayAssist(): Promise<void> {
  if (!isNativeAndroid()) return;
  try {
    await ShareReceiver.stopOverlayAssist();
  } catch {
    // Ignore
  }
}

export async function consumeNativeOverlayUpdates(): Promise<OverlayUpdatesPayload | null> {
  if (!isNativeAndroid()) return null;
  try {
    return await ShareReceiver.consumeOverlayUpdates();
  } catch {
    return null;
  }
}

export async function captureBrowserDisplayFrame(): Promise<UploadedImage | null> {
  if (!canBrowserDisplayCapture()) return null;
  let stream: MediaStream | null = null;
  try {
    stream = await navigator.mediaDevices.getDisplayMedia({
      video: true,
      audio: false,
    });
    const video = document.createElement('video');
    video.srcObject = stream;
    video.muted = true;
    await video.play();

    await new Promise<void>((resolve) => {
      if (video.readyState >= 2 && video.videoWidth > 0) {
        resolve();
        return;
      }
      video.onloadeddata = () => resolve();
      window.setTimeout(resolve, 400);
    });

    const w = video.videoWidth || 1280;
    const h = video.videoHeight || 720;
    const scale = Math.min(1, 1440 / Math.max(w, h));
    const targetW = Math.max(1, Math.round(w * scale));
    const targetH = Math.max(1, Math.round(h * scale));

    const canvas = document.createElement('canvas');
    canvas.width = targetW;
    canvas.height = targetH;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;

    ctx.drawImage(video, 0, 0, targetW, targetH);
    const dataUrl = canvas.toDataURL('image/jpeg', 0.84);
    const base64 = dataUrl.split(',')[1] ?? '';
    if (!base64) return null;

    return {
      id: createId('scan'),
      mimeType: 'image/jpeg',
      base64,
      previewDataUrl: dataUrl,
      name: 'screen_scan.jpg',
    };
  } finally {
    if (stream) {
      stream.getTracks().forEach((track) => track.stop());
    }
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
