import type { FriendAccount, ParticipationEntry } from '../types';
import type { OverlayPendingParticipation } from './nativeShare';

export function mergeOverlayParticipations(params: {
  existingHistory: ParticipationEntry[];
  existingFriends: FriendAccount[];
  participations: OverlayPendingParticipation[];
}): {
  nextHistory: ParticipationEntry[];
  nextFriends: FriendAccount[];
  changed: boolean;
} {
  const { existingHistory, existingFriends, participations } = params;
  if (!participations || participations.length === 0) {
    return { nextHistory: existingHistory, nextFriends: existingFriends, changed: false };
  }

  const existingIds = new Set(existingHistory.map((h) => h.id));
  const addedEntries: ParticipationEntry[] = [];
  const tagBumpCounts = new Map<string, { count: number; ts: number }>();
  const dmBumpCounts = new Map<string, { count: number; ts: number }>();

  for (const item of participations) {
    if (!item?.entry || existingIds.has(item.entry.id)) continue;
    existingIds.add(item.entry.id);
    addedEntries.push(item.entry);
    const ts = item.entry.createdAt || Date.now();

    for (const id of item.taggedFriendIds ?? []) {
      const prev = tagBumpCounts.get(id);
      tagBumpCounts.set(id, {
        count: (prev?.count ?? 0) + 1,
        ts: Math.max(prev?.ts ?? 0, ts),
      });
    }
    for (const id of item.dmFriendIds ?? []) {
      const prev = dmBumpCounts.get(id);
      dmBumpCounts.set(id, {
        count: (prev?.count ?? 0) + 1,
        ts: Math.max(prev?.ts ?? 0, ts),
      });
    }
  }

  if (addedEntries.length === 0) {
    return { nextHistory: existingHistory, nextFriends: existingFriends, changed: false };
  }

  const nextHistory = [...addedEntries.reverse(), ...existingHistory];
  const nextFriends = existingFriends.map((f) => {
    const tagBump = tagBumpCounts.get(f.id);
    const dmBump = dmBumpCounts.get(f.id);
    if (!tagBump && !dmBump) return f;
    return {
      ...f,
      tagCount: f.tagCount + (tagBump?.count ?? 0),
      lastTaggedAt: tagBump ? Math.max(f.lastTaggedAt ?? 0, tagBump.ts) : f.lastTaggedAt,
      dmCount: f.dmCount + (dmBump?.count ?? 0),
      lastDmAt: dmBump ? Math.max(f.lastDmAt ?? 0, dmBump.ts) : f.lastDmAt,
    };
  });

  return { nextHistory, nextFriends, changed: true };
}
