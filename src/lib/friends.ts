import type { FriendAccount } from '../types';

const INSTAGRAM_URL_HANDLE_RE =
  /(?:https?:\/\/)?(?:www\.)?instagram\.com\/([A-Za-z0-9._]{1,30})\/?(?:\?.*)?$/i;
const HANDLE_RE = /^[A-Za-z0-9._]{1,30}$/;

export function normalizeHandle(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';

  const urlMatch = trimmed.match(INSTAGRAM_URL_HANDLE_RE);
  const candidate = urlMatch ? urlMatch[1] : trimmed;
  const cleaned = candidate.replace(/^@+/, '').replace(/[,;:!?)\]]+$/g, '').trim();

  if (!cleaned || !HANDLE_RE.test(cleaned)) {
    return '';
  }

  // Filter out common non-account Instagram paths
  const reserved = new Set(['p', 'reel', 'reels', 'tv', 'stories', 'explore', 'accounts']);
  if (reserved.has(cleaned.toLowerCase())) {
    return '';
  }

  return `@${cleaned}`;
}

export function parseBulkHandles(input: string): string[] {
  const tokens = input
    .split(/[\s,;]+/)
    .map((part) => normalizeHandle(part))
    .filter(Boolean);

  const seen = new Set<string>();
  const result: string[] = [];

  for (const handle of tokens) {
    const key = handle.toLowerCase();
    if (!seen.has(key)) {
      seen.add(key);
      result.push(handle);
    }
  }

  return result;
}

export function pickRotatedFriends(
  friends: FriendAccount[],
  role: 'tag' | 'dm',
  count: number,
  excludeHandles: string[] = [],
  offset = 0,
): FriendAccount[] {
  if (count <= 0) return [];

  const excluded = new Set(
    excludeHandles
      .map((h) => normalizeHandle(h).toLowerCase())
      .filter(Boolean),
  );

  const eligible = friends
    .filter((f) => f.active)
    .filter((f) => (role === 'tag' ? f.canTag : f.canDm))
    .filter((f) => !excluded.has(normalizeHandle(f.handle).toLowerCase()))
    .sort((a, b) => {
      const aLast = role === 'tag' ? (a.lastTaggedAt ?? 0) : (a.lastDmAt ?? 0);
      const bLast = role === 'tag' ? (b.lastTaggedAt ?? 0) : (b.lastDmAt ?? 0);
      if (aLast !== bLast) return aLast - bLast;

      const aCount = role === 'tag' ? a.tagCount : a.dmCount;
      const bCount = role === 'tag' ? b.tagCount : b.dmCount;
      if (aCount !== bCount) return aCount - bCount;

      return a.handle.localeCompare(b.handle, 'de');
    });

  if (eligible.length === 0) return [];

  const normalizedOffset = ((offset % eligible.length) + eligible.length) % eligible.length;
  const rotated = [
    ...eligible.slice(normalizedOffset),
    ...eligible.slice(0, normalizedOffset),
  ];

  return rotated.slice(0, Math.min(count, rotated.length));
}

export function composeFinalComment(body: string, taggedHandles: string[]): string {
  const cleanBody = body.trim();
  const cleanTags = taggedHandles
    .map((h) => normalizeHandle(h))
    .filter(Boolean);

  if (cleanTags.length === 0) {
    return cleanBody.replace(/\{\{TAGS\}\}/g, '').replace(/\s{2,}/g, ' ').trim();
  }

  const tagString = cleanTags.join(' ');
  if (cleanBody.includes('{{TAGS}}')) {
    return cleanBody.replace(/\{\{TAGS\}\}/g, tagString).replace(/\s{2,}/g, ' ').trim();
  }

  if (!cleanBody) {
    return tagString;
  }

  return `${cleanBody} ${tagString}`;
}
