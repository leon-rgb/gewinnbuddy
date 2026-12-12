import type { ParticipationEntry } from '../types';

export const ONE_HOUR_MS = 3_600_000;

export interface RollingHourStats {
  countLastHour: number;
  maxPerHour: number;
  remaining: number;
  isLimitReached: boolean;
  nextSlotInMs: number;
  nextSlotFormatted: string;
}

export function formatWaitDuration(ms: number): string {
  if (ms <= 0) return 'jetzt frei';
  const totalSeconds = Math.ceil(ms / 1000);
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  if (minutes >= 60) {
    return '60 Min.';
  }
  if (minutes === 0) {
    return `${seconds} Sek.`;
  }
  return `${minutes} Min. ${seconds.toString().padStart(2, '0')} Sek.`;
}

export function getRollingHourStats(
  entries: ParticipationEntry[],
  maxPerHour: number,
  nowMs = Date.now(),
): RollingHourStats {
  const safeMax = Math.max(1, Math.min(50, Math.round(maxPerHour || 20)));
  const cutoff = nowMs - ONE_HOUR_MS;
  const recent = entries
    .filter((entry) => entry.createdAt > cutoff && entry.createdAt <= nowMs + 60_000)
    .sort((a, b) => a.createdAt - b.createdAt);

  const countLastHour = recent.length;
  const remaining = Math.max(0, safeMax - countLastHour);
  const isLimitReached = countLastHour >= safeMax;

  let nextSlotInMs = 0;
  if (recent.length > 0 && isLimitReached) {
    const oldestRelevant = recent[recent.length - safeMax];
    nextSlotInMs = Math.max(0, oldestRelevant.createdAt + ONE_HOUR_MS - nowMs);
  }

  return {
    countLastHour,
    maxPerHour: safeMax,
    remaining,
    isLimitReached,
    nextSlotInMs,
    nextSlotFormatted: formatWaitDuration(nextSlotInMs),
  };
}
