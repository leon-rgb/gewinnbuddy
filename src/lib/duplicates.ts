import type { ParticipationEntry } from '../types';
import { normalizeHandle } from './friends';

const SHORTCODE_RE = /instagram\.com\/(?:p|reel|tv|reels)\/([A-Za-z0-9_-]+)/i;
const TWENTY_ONE_DAYS_MS = 21 * 24 * 60 * 60 * 1000;
const FORTY_EIGHT_HOURS_MS = 48 * 60 * 60 * 1000;

export function extractInstagramShortcode(textOrUrl?: string): string | null {
  if (!textOrUrl) return null;
  const match = textOrUrl.match(SHORTCODE_RE);
  return match ? match[1] : null;
}

export function extractFirstInstagramUrl(textOrUrl?: string): string | null {
  if (!textOrUrl) return null;
  const match = textOrUrl.match(/https?:\/\/(?:www\.)?instagram\.com\/[^\s)]+/i);
  return match ? match[0] : null;
}

function tokenizePrize(prize: string): Set<string> {
  const words = prize
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s]/gu, ' ')
    .split(/\s+/)
    .filter((w) => w.length >= 3);
  return new Set(words);
}

function computeTokenOverlap(a: string, b: string): number {
  const tokensA = tokenizePrize(a);
  const tokensB = tokenizePrize(b);
  if (tokensA.size === 0 || tokensB.size === 0) return 0;

  let overlap = 0;
  for (const token of tokensA) {
    if (tokensB.has(token)) overlap += 1;
  }
  return overlap / Math.min(tokensA.size, tokensB.size);
}

export function findDuplicateEntry(
  entries: ParticipationEntry[],
  candidate: { postUrl?: string; organizerHandle?: string; prize?: string },
  nowMs = Date.now(),
): ParticipationEntry | null {
  const candidateCode = extractInstagramShortcode(candidate.postUrl);
  if (candidateCode) {
    const exactMatch = entries.find((entry) => entry.postShortcode === candidateCode);
    if (exactMatch) return exactMatch;
  }

  const candidateOrganizer = normalizeHandle(candidate.organizerHandle ?? '').toLowerCase();
  if (!candidateOrganizer) return null;

  for (const entry of entries) {
    const entryOrganizer = normalizeHandle(entry.organizerHandle).toLowerCase();
    if (entryOrganizer !== candidateOrganizer) continue;

    const ageMs = Math.max(0, nowMs - entry.createdAt);
    if (ageMs > TWENTY_ONE_DAYS_MS) continue;

    if (candidate.prize && entry.prize) {
      const overlap = computeTokenOverlap(candidate.prize, entry.prize);
      if (overlap >= 0.5) return entry;
    }

    if (ageMs <= FORTY_EIGHT_HOURS_MS) {
      return entry;
    }
  }

  return null;
}
