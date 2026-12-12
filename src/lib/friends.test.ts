import { describe, expect, it } from 'vitest';
import type { FriendAccount } from '../types';
import {
  composeFinalComment,
  normalizeHandle,
  parseBulkHandles,
  pickRotatedFriends,
} from './friends';

function makeFriend(overrides: Partial<FriendAccount> & { id: string; handle: string }): FriendAccount {
  return {
    canTag: true,
    canDm: true,
    active: true,
    tagCount: 0,
    lastTaggedAt: null,
    dmCount: 0,
    lastDmAt: null,
    ...overrides,
  };
}

describe('friends helpers', () => {
  it('normalizes handles and Instagram profile URLs', () => {
    expect(normalizeHandle('anna_test')).toBe('@anna_test');
    expect(normalizeHandle('  @max.mueller, ')).toBe('@max.mueller');
    expect(normalizeHandle('https://www.instagram.com/lisa_99/?igsh=123')).toBe('@lisa_99');
    expect(normalizeHandle('https://instagram.com/p/ABC123/')).toBe('');
    expect(normalizeHandle('')).toBe('');
  });

  it('parses and deduplicates bulk friend handles case-insensitively', () => {
    const parsed = parseBulkHandles('@Anna_1, max_2\n@ANNA_1  https://instagram.com/lisa_3');
    expect(parsed).toEqual(['@Anna_1', '@max_2', '@lisa_3']);
  });

  it('rotates least-recently-used active friends and excludes organizers', () => {
    const friends = [
      makeFriend({ id: '1', handle: '@host_brand', lastTaggedAt: null }),
      makeFriend({ id: '2', handle: '@paused_friend', active: false, lastTaggedAt: null }),
      makeFriend({ id: '3', handle: '@anna', lastTaggedAt: 200 }),
      makeFriend({ id: '4', handle: '@max', lastTaggedAt: 100 }),
      makeFriend({ id: '5', handle: '@lisa', lastTaggedAt: null }),
    ];

    const firstPick = pickRotatedFriends(friends, 'tag', 2, ['@host_brand'], 0);
    expect(firstPick.map((f) => f.handle)).toEqual(['@lisa', '@max']);

    const rotatedPick = pickRotatedFriends(friends, 'tag', 2, ['@host_brand'], 1);
    expect(rotatedPick.map((f) => f.handle)).toEqual(['@max', '@anna']);
  });

  it('composes comment body cleanly with tagged friend handles', () => {
    expect(composeFinalComment('Pizza ist mein Favorit!', ['@anna', '@max'])).toBe(
      'Pizza ist mein Favorit! @anna @max',
    );
    expect(composeFinalComment('Ich nehme {{TAGS}} mit!', ['@anna'])).toBe(
      'Ich nehme @anna mit!',
    );
  });
});
