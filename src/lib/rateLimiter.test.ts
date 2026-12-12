import { describe, expect, it } from 'vitest';
import type { ParticipationEntry } from '../types';
import { formatWaitDuration, getRollingHourStats, ONE_HOUR_MS } from './rateLimiter';

function makeEntry(createdAt: number, idx = 0): ParticipationEntry {
  return {
    id: `p_${idx}`,
    createdAt,
    organizerHandle: '@brand',
    prize: 'Gewinn',
    deadlineIso: null,
    deadlineText: '20.12.2026',
    commentUsed: 'Toll!',
    taggedFriends: [],
    dmFriends: [],
    outcome: 'open',
  };
}

describe('rateLimiter', () => {
  it('counts only entries within the rolling 60-minute window', () => {
    const now = 1_700_000_000_000;
    const entries = [
      makeEntry(now - ONE_HOUR_MS - 1000, 1), // expired from window
      makeEntry(now - ONE_HOUR_MS + 10_000, 2), // inside window
      makeEntry(now - 5000, 3), // inside window
    ];

    const stats = getRollingHourStats(entries, 20, now);
    expect(stats.countLastHour).toBe(2);
    expect(stats.remaining).toBe(18);
    expect(stats.isLimitReached).toBe(false);
    expect(stats.nextSlotInMs).toBe(0);
  });

  it('locks and calculates exact wait duration when limit (20/h) is reached', () => {
    const now = 1_700_000_000_000;
    const entries = Array.from({ length: 20 }, (_, i) =>
      makeEntry(now - (20 - i) * 60_000, i),
    );

    const stats = getRollingHourStats(entries, 20, now);
    expect(stats.countLastHour).toBe(20);
    expect(stats.remaining).toBe(0);
    expect(stats.isLimitReached).toBe(true);
    expect(stats.nextSlotInMs).toBe(40 * 60_000);
    expect(formatWaitDuration(stats.nextSlotInMs)).toBe('40 Min. 00 Sek.');
  });
});
