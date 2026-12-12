export type AppTab = 'analyze' | 'friends' | 'profile' | 'history';

export type CommentTone = 'casual' | 'short' | 'enthusiastic';
export type EmojiLevel = 'none' | 'subtle' | 'normal';
export type GeminiModel = string;
export type AppTheme = 'dark' | 'light';

export interface FriendAccount {
  id: string;
  handle: string;
  label?: string;
  canTag: boolean;
  canDm: boolean;
  active: boolean;
  tagCount: number;
  lastTaggedAt: number | null;
  dmCount: number;
  lastDmAt: number | null;
}

export interface UserProfile {
  favoriteFood: string;
  travelDestinations: string;
  hobbies: string;
  styleAndColors: string;
  aboutMeNotes: string;
  tone: CommentTone;
  emojiLevel: EmojiLevel;
}

export interface AppSettings {
  geminiApiKey: string;
  geminiModel: GeminiModel;
  maxPerHour: number;
  theme: AppTheme;
  autoSubmitActions: boolean;
}

export type GiveawayTaskType =
  | 'follow'
  | 'like'
  | 'save'
  | 'comment'
  | 'story'
  | 'dm_share'
  | 'extra';

export interface GiveawayTask {
  id: string;
  type: GiveawayTaskType;
  label: string;
  detail?: string;
  optional?: boolean;
  targetHandles?: string[];
  completed: boolean;
}

export type GiveawayStatus = 'active' | 'ending_soon' | 'expired' | 'unknown';

export interface GiveawayAnalysis {
  isGiveaway: boolean;
  notGiveawayReason?: string;
  organizerHandle: string;
  coHostHandles: string[];
  prize: string;
  deadlineText: string;
  deadlineIso: string | null;
  postAgeHint: string;
  status: GiveawayStatus;
  statusSummary: string;
  tagCount: number;
  requiresDmShare: boolean;
  dmShareCount: number;
  requiresStory: boolean;
  storyIsOptional: boolean;
  detectedQuestion: string | null;
  profileMatchNote: string | null;
  commentBodies: string[];
  tasks: GiveawayTask[];
  sourceEngine: 'gemini' | 'local-fallback';
}

export type ParticipationOutcome = 'open' | 'won' | 'ended';

export interface ParticipationEntry {
  id: string;
  createdAt: number;
  organizerHandle: string;
  prize: string;
  postUrl?: string;
  postShortcode?: string;
  deadlineIso: string | null;
  deadlineText: string;
  commentUsed: string;
  taggedFriends: string[];
  dmFriends: string[];
  outcome: ParticipationOutcome;
}

export interface UploadedImage {
  id: string;
  mimeType: 'image/jpeg';
  base64: string;
  previewDataUrl: string;
  name?: string;
}

export interface BackupPayload {
  version: 1;
  exportedAt: string;
  friends: FriendAccount[];
  profile: UserProfile;
  settings: Pick<AppSettings, 'maxPerHour' | 'theme' | 'geminiModel'> & {
    autoSubmitActions?: boolean;
  };
  history: ParticipationEntry[];
}
