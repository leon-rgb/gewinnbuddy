import type { AppSettings, FriendAccount, ParticipationEntry, UserProfile } from '../types';

const STORAGE_KEYS = {
  friends: 'gewinnbuddy.friends.v1',
  profile: 'gewinnbuddy.profile.v1',
  settings: 'gewinnbuddy.settings.v1',
  history: 'gewinnbuddy.history.v1',
} as const;

export const DEFAULT_GEMINI_MODEL = 'gemini-3.5-flash-lite';

export const FALLBACK_GEMINI_MODELS = [
  'gemini-3.5-flash-lite',
  'gemini-3.8-flash',
  'gemini-4-hydrogen',
  'gemini-3.6-flash',
  'gemini-3.1-flash-lite',
] as const;

const DEPRECATED_MODELS = new Set([
  'gemini-2.5-flash',
  'gemini-2.5-flash-lite',
  'gemini-2.0-flash',
  'gemini-1.5-flash',
]);

export const DEFAULT_PROFILE: UserProfile = {
  favoriteFood: '',
  travelDestinations: '',
  hobbies: '',
  styleAndColors: '',
  aboutMeNotes: '',
  tone: 'casual',
  emojiLevel: 'subtle',
};

export const DEFAULT_SETTINGS: AppSettings = {
  geminiApiKey: '',
  geminiModel: DEFAULT_GEMINI_MODEL,
  maxPerHour: 20,
  theme: 'dark',
  autoSubmitActions: true,
};

function safeRead<T>(key: string, fallback: T): T {
  try {
    const raw = window.localStorage.getItem(key);
    if (!raw) return fallback;
    const parsed = JSON.parse(raw) as T;
    return parsed ?? fallback;
  } catch {
    return fallback;
  }
}

function safeWrite<T>(key: string, value: T): void {
  try {
    window.localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Ignore storage quota issues gracefully
  }
}

export function loadFriends(): FriendAccount[] {
  const data = safeRead<FriendAccount[]>(STORAGE_KEYS.friends, []);
  return Array.isArray(data) ? data : [];
}

export function saveFriends(friends: FriendAccount[]): void {
  safeWrite(STORAGE_KEYS.friends, friends);
}

export function loadProfile(): UserProfile {
  const data = safeRead<Partial<UserProfile>>(STORAGE_KEYS.profile, {});
  return { ...DEFAULT_PROFILE, ...data };
}

export function saveProfile(profile: UserProfile): void {
  safeWrite(STORAGE_KEYS.profile, profile);
}

export function loadSettings(): AppSettings {
  const data = safeRead<Partial<AppSettings>>(STORAGE_KEYS.settings, {});
  const merged = { ...DEFAULT_SETTINGS, ...data };
  const clampedLimit = Number.isFinite(merged.maxPerHour)
    ? Math.max(1, Math.min(50, Math.round(merged.maxPerHour)))
    : 20;
  const rawModel = typeof merged.geminiModel === 'string' ? merged.geminiModel.trim() : '';
  const geminiModel =
    !rawModel || DEPRECATED_MODELS.has(rawModel) ? DEFAULT_GEMINI_MODEL : rawModel;
  return {
    ...merged,
    geminiModel,
    maxPerHour: clampedLimit,
    autoSubmitActions: merged.autoSubmitActions ?? true,
  };
}

export function saveSettings(settings: AppSettings): void {
  safeWrite(STORAGE_KEYS.settings, settings);
}

export function loadHistory(): ParticipationEntry[] {
  const data = safeRead<ParticipationEntry[]>(STORAGE_KEYS.history, []);
  return Array.isArray(data) ? data : [];
}

export function saveHistory(history: ParticipationEntry[]): void {
  safeWrite(STORAGE_KEYS.history, history);
}

export function createId(prefix = 'id'): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}_${crypto.randomUUID().slice(0, 8)}`;
  }
  return `${prefix}_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 7)}`;
}
