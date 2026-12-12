import { describe, expect, it } from 'vitest';
import type { ParticipationEntry } from '../types';
import {
  extractFirstInstagramUrl,
  extractInstagramShortcode,
  findDuplicateEntry,
} from './duplicates';

describe('duplicates detector', () => {
  const existing: ParticipationEntry[] = [
    {
      id: '1',
      createdAt: 1_700_000_000_000,
      organizerHandle: '@bella.cucina.muc',
      prize: 'Große Italienische Feinkost-Box',
      postUrl: 'https://www.instagram.com/p/C9xyz123/',
      postShortcode: 'C9xyz123',
      deadlineIso: null,
      deadlineText: '20.12.2026',
      commentUsed: 'Pizza!',
      taggedFriends: ['@anna'],
      dmFriends: [],
      outcome: 'open',
    },
  ];

  it('extracts Instagram shortcodes from posts and reels', () => {
    expect(extractInstagramShortcode('https://www.instagram.com/reel/AbCdEf12/?igsh=xyz')).toBe(
      'AbCdEf12',
    );
    expect(extractFirstInstagramUrl('Schau mal https://instagram.com/p/C9xyz123/ an')).toBe(
      'https://instagram.com/p/C9xyz123/',
    );
  });

  it('matches duplicates by shortcode or organizer + prize similarity', () => {
    expect(
      findDuplicateEntry(existing, {
        postUrl: 'https://instagram.com/p/C9xyz123/',
      })?.id,
    ).toBe('1');

    expect(
      findDuplicateEntry(
        existing,
        {
          organizerHandle: '@bella.cucina.muc',
          prize: 'Italienische Feinkost-Box im Wert von 120€',
        },
        1_700_050_000_000,
      )?.id,
    ).toBe('1');

    expect(
      findDuplicateEntry(
        existing,
        {
          organizerHandle: '@anderer.shop',
          prize: 'Kaffeemaschine',
        },
        1_700_050_000_000,
      ),
    ).toBeNull();
  });
});
