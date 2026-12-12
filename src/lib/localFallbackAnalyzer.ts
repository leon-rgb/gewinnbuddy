import type {
  CommentTone,
  EmojiLevel,
  GiveawayAnalysis,
  GiveawayStatus,
  GiveawayTask,
  UserProfile,
} from '../types';
import { normalizeHandle } from './friends';

const WORD_NUMBERS: Record<string, number> = {
  ein: 1,
  eine: 1,
  einen: 1,
  zwei: 2,
  drei: 3,
  vier: 4,
  fünf: 5,
};

function parseWordOrDigit(raw: string): number {
  const lower = raw.toLowerCase().trim();
  if (lower in WORD_NUMBERS) return WORD_NUMBERS[lower];
  const parsed = Number.parseInt(lower, 10);
  return Number.isFinite(parsed) && parsed > 0 ? Math.min(parsed, 10) : 1;
}

function extractHandles(text: string): string[] {
  const matches = text.match(/@[A-Za-z0-9._]{1,30}/g) ?? [];
  const seen = new Set<string>();
  const result: string[] = [];
  for (const match of matches) {
    const norm = normalizeHandle(match);
    if (!norm) continue;
    const key = norm.toLowerCase();
    if (!seen.has(key)) {
      seen.add(key);
      result.push(norm);
    }
  }
  return result;
}

function parseGermanDeadline(
  text: string,
  now: Date,
): { deadlineIso: string | null; deadlineText: string; status: GiveawayStatus; statusSummary: string } {
  const relativeOld = text.match(/vor\s+(\d+)\s+(woche|wochen|monat|monaten|jahr|jahren)/i);
  if (relativeOld && /bis\s+(?:sonntag|montag|dienstag|mittwoch|donnerstag|freitag|samstag|morgen|heute)/i.test(text)) {
    return {
      deadlineIso: null,
      deadlineText: 'Relatives Datum bei älterem Post',
      status: 'expired',
      statusSummary: `Post wirkt bereits älter (${relativeOld[0]}) — vermutlich abgelaufen.`,
    };
  }

  const dateMatch = text.match(/(\d{1,2})\.(\d{1,2})\.(?:(\d{2,4}))?(?:\s*(?:um\s*)?(\d{1,2})[:.](\d{2}))?/);
  if (!dateMatch) {
    return {
      deadlineIso: null,
      deadlineText: 'Kein konkretes Enddatum im Text erkannt',
      status: 'unknown',
      statusSummary: 'Laufzeit unklar — bitte Datum im Originalpost prüfen.',
    };
  }

  const day = Number.parseInt(dateMatch[1], 10);
  const month = Number.parseInt(dateMatch[2], 10);
  let year = now.getFullYear();
  if (dateMatch[3]) {
    const rawYear = Number.parseInt(dateMatch[3], 10);
    year = rawYear < 100 ? 2000 + rawYear : rawYear;
  }

  const hour = dateMatch[4] ? Number.parseInt(dateMatch[4], 10) : 23;
  const minute = dateMatch[5] ? Number.parseInt(dateMatch[5], 10) : 59;

  if (month < 1 || month > 12 || day < 1 || day > 31) {
    return {
      deadlineIso: null,
      deadlineText: dateMatch[0],
      status: 'unknown',
      statusSummary: 'Datum nicht eindeutig lesbar — bitte im Post prüfen.',
    };
  }

  const parsedDate = new Date(year, month - 1, day, Math.min(23, hour), Math.min(59, minute), 59);
  const diffMs = parsedDate.getTime() - now.getTime();
  const formatted = `${String(day).padStart(2, '0')}.${String(month).padStart(2, '0')}.${year}`;

  if (diffMs < 0) {
    return {
      deadlineIso: parsedDate.toISOString(),
      deadlineText: formatted,
      status: 'expired',
      statusSummary: `Teilnahmeschluss am ${formatted} ist bereits abgelaufen.`,
    };
  }

  if (diffMs <= 24 * 60 * 60 * 1000) {
    const hoursLeft = Math.max(1, Math.ceil(diffMs / 3_600_000));
    return {
      deadlineIso: parsedDate.toISOString(),
      deadlineText: formatted,
      status: 'ending_soon',
      statusSummary: `Endet bald (${formatted}, noch ca. ${hoursLeft} Std.).`,
    };
  }

  const daysLeft = Math.ceil(diffMs / (24 * 60 * 60 * 1000));
  return {
    deadlineIso: parsedDate.toISOString(),
    deadlineText: formatted,
    status: 'active',
    statusSummary: `Läuft noch bis ${formatted} (noch ca. ${daysLeft} Tage).`,
  };
}

function detectQuestionTopic(text: string): {
  question: string | null;
  topic: 'food' | 'travel' | 'hobby' | 'style' | 'general' | null;
} {
  const lower = text.toLowerCase();

  // Extract explicit prompt/question phrase
  const explicitMatch =
    text.match(/(?:verrate(?:t)?\s+uns(?:\s+in\s+den\s+kommentaren)?[,]?\s*([^.!?\n]{6,120}[.?!]?))/i) ||
    text.match(/(?:kommentiere(?:t)?[,]?\s*([^.!?\n]{6,120}[.?!]?))/i) ||
    text.match(/([^.!?\n]{6,120}\?)/);

  const extracted = explicitMatch ? explicitMatch[1].trim() : null;

  if (/(?:isst|esst|essen|gericht|kochen|snack|pizza|pasta|restaurant|frühstück|rezept|geschmack|schmeckt|drink|getränk|kaffee)/i.test(lower)) {
    return { question: extracted ?? 'Was isst oder genießt du am liebsten?', topic: 'food' };
  }
  if (/(?:reist|reise|urlaub|reiseziel|destination|stadt|land|strand|berge|ausflug|hotel|kurztrip|wohin)/i.test(lower)) {
    return { question: extracted ?? 'Wohin würdest du am liebsten reisen?', topic: 'travel' };
  }
  if (/(?:hobby|hobbys|freizeit|wochenende|sport|machst du gerne|entspannen)/i.test(lower)) {
    return { question: extracted ?? 'Was machst du in deiner Freizeit am liebsten?', topic: 'hobby' };
  }
  if (/(?:farbe|stil|outfit|design|look|welches modell|favorit)/i.test(lower)) {
    return { question: extracted ?? 'Welcher Stil bzw. welche Farbe gefällt dir am besten?', topic: 'style' };
  }
  if (extracted || /(?:warum|wieso|weshalb|womit|welcher|welche|welches|was würdest)/i.test(lower)) {
    return { question: extracted ?? 'Beitrag beantworten / persönliche Antwort schreiben', topic: 'general' };
  }
  return { question: null, topic: null };
}

function decorateComment(text: string, tone: CommentTone, emojiLevel: EmojiLevel, idx: number): string {
  let base = text.trim();
  if (tone === 'short' && base.length > 75) {
    base = base.split('—')[0].split(',')[0].trim();
    if (!/[.!?]$/.test(base)) base += '!';
  } else if (tone === 'enthusiastic' && !base.endsWith('!')) {
    base = `${base.replace(/[.]+$/, '')}!`;
  }

  if (emojiLevel === 'none') return base;
  const subtle = ['🙌', '✨', '🍀'];
  const normal = ['🙌✨', '😍🍀', '🎉🔥'];
  const suffix = emojiLevel === 'normal' ? normal[idx % normal.length] : subtle[idx % subtle.length];
  return `${base} ${suffix}`;
}

export function buildCommentsFromHint(
  hint: string,
  profile: UserProfile,
): string[] {
  const cleanHint = hint.trim();
  const candidates = [
    `Ganz klar ${cleanHint} — da wäre ich sofort dabei!`,
    `Für mich eindeutig ${cleanHint}, das passt einfach perfekt.`,
    `Mein Favorit ist ${cleanHint}! Ich drücke die Daumen.`,
  ];
  return candidates.map((c, idx) => decorateComment(c, profile.tone, profile.emojiLevel, idx));
}

function buildQuestionComments(
  topic: 'food' | 'travel' | 'hobby' | 'style' | 'general' | null,
  profile: UserProfile,
  customHint?: string,
): { commentBodies: string[]; profileMatchNote: string | null } {
  if (customHint && customHint.trim().length > 0) {
    return {
      commentBodies: buildCommentsFromHint(customHint, profile),
      profileMatchNote: `Antwort anhand deines Stichworts „${customHint.trim()}“ erstellt.`,
    };
  }

  const pickAnswer = (raw: string, fallback: string): { value: string; fromProfile: boolean } => {
    const clean = raw.trim();
    return clean.length > 0 ? { value: clean, fromProfile: true } : { value: fallback, fromProfile: false };
  };

  if (topic === 'food') {
    const { value, fromProfile } = pickAnswer(profile.favoriteFood, 'frische Steinofenpizza und Pasta');
    const rawBodies = [
      `Am allerliebsten esse ich ${value} — da kann ich einfach nicht nein sagen!`,
      `Ganz klar ${value}, dafür lasse ich alles andere stehen.`,
      `Bei mir ganz oben auf der Liste: ${value}! Da mache ich super gerne mit.`,
    ];
    return {
      commentBodies: rawBodies.map((b, i) => decorateComment(b, profile.tone, profile.emojiLevel, i)),
      profileMatchNote: fromProfile
        ? `Aus deinem Steckbrief (Lieblingsessen: ${value}) übernommen.`
        : 'Kein Lieblingsessen im Steckbrief hinterlegt — sinnvolle Standard-Antwort erstellt.',
    };
  }

  if (topic === 'travel') {
    const { value, fromProfile } = pickAnswer(profile.travelDestinations, 'Italien oder ans Meer in den Süden');
    const rawBodies = [
      `Am liebsten würde ich direkt nach ${value} fahren — einfach raus und abschalten!`,
      `Mein absolutes Traumziel wäre ${value}, das wäre eine perfekte Auszeit.`,
      `Ganz klar ${value}! Da hätte ich sofort Lust auf Kofferpacken.`,
    ];
    return {
      commentBodies: rawBodies.map((b, i) => decorateComment(b, profile.tone, profile.emojiLevel, i)),
      profileMatchNote: fromProfile
        ? `Aus deinem Steckbrief (Reiseziele: ${value}) übernommen.`
        : 'Keine Reiseziele im Steckbrief hinterlegt — allgemeine Reiseantwort erstellt.',
    };
  }

  if (topic === 'hobby') {
    const { value, fromProfile } = pickAnswer(profile.hobbies, 'gutes Essen mit Freunden und draußen unterwegs sein');
    const rawBodies = [
      `In meiner Freizeit mache ich am liebsten ${value} — das macht den Kopf frei.`,
      `Ganz klar ${value}! Dafür nehme ich mir am Wochenende am liebsten Zeit.`,
      `Am meisten Spaß macht mir ${value}, da würde der Gewinn super passen.`,
    ];
    return {
      commentBodies: rawBodies.map((b, i) => decorateComment(b, profile.tone, profile.emojiLevel, i)),
      profileMatchNote: fromProfile
        ? `Aus deinem Steckbrief (Hobbys: ${value}) übernommen.`
        : 'Keine Hobbys im Steckbrief — allgemeine Freizeit-Antwort erstellt.',
    };
  }

  if (topic === 'style') {
    const { value, fromProfile } = pickAnswer(profile.styleAndColors, 'schlichte Naturtöne oder klassisches Schwarz');
    const rawBodies = [
      `Mir gefällt am besten ${value} — das passt einfach zu allem.`,
      `Ich würde mich eindeutig für ${value} entscheiden, sieht mega stimmig aus.`,
      `Ganz klar ${value}, genau mein Geschmack!`,
    ];
    return {
      commentBodies: rawBodies.map((b, i) => decorateComment(b, profile.tone, profile.emojiLevel, i)),
      profileMatchNote: fromProfile
        ? `Aus deinem Steckbrief (Stil & Farben: ${value}) übernommen.`
        : 'Kein Stil im Steckbrief — stimmige Standard-Antwort erstellt.',
    };
  }

  if (topic === 'general') {
    const noteHint = profile.aboutMeNotes.trim() || profile.hobbies.trim() || profile.favoriteFood.trim();
    const rawBodies = noteHint
      ? [
          `Mega starkes Gewinnspiel — passt bei mir (${noteHint}) wie die Faust aufs Auge!`,
          `Da bin ich super gerne im Lostopf, genau mein Ding.`,
          `Richtig schöne Aktion, da versuche ich direkt mal mein Glück!`,
        ]
      : [
          'Mega starkes Gewinnspiel, da hüpfe ich direkt mit in den Lostopf!',
          'Richtig tolle Aktion — ich drücke mir selbst und allen hier die Daumen.',
          'Was für ein schöner Gewinn, da mache ich super gerne mit!',
        ];
    return {
      commentBodies: rawBodies.map((b, i) => decorateComment(b, profile.tone, profile.emojiLevel, i)),
      profileMatchNote: noteHint
        ? 'Steckbrief berücksichtigt (bei offenen Detailfragen kurz oben prüfen).'
        : 'Hinweis: Bei konkreten Fragen im Screenshot liefert ein Gemini API-Key noch präzisere Antworten.',
    };
  }

  const defaultBodies = [
    'Mega schönes Gewinnspiel, da mache ich super gerne mit!',
    'Toller Gewinn — ich versuche mal mein Glück im Lostopf.',
    'Richtig coole Aktion, da bin ich sehr gerne dabei!',
  ];
  return {
    commentBodies: defaultBodies.map((b, i) => decorateComment(b, profile.tone, profile.emojiLevel, i)),
    profileMatchNote: null,
  };
}

export function analyzeLocallyFallback(params: {
  captionText: string;
  imageCount: number;
  profile: UserProfile;
  customHint?: string;
  now?: Date;
}): GiveawayAnalysis {
  const { captionText, imageCount, profile, customHint, now = new Date() } = params;
  const text = captionText.trim();
  const lower = text.toLowerCase();

  if (!text && imageCount > 0) {
    return {
      isGiveaway: false,
      notGiveawayReason:
        'Für Screenshot-Erkennung bitte deinen kostenlosen Google Gemini API-Key unter „Steckbrief“ hinterlegen (oder zusätzlich den Post-Text einfügen).',
      organizerHandle: '',
      coHostHandles: [],
      prize: 'Screenshot ohne Text',
      deadlineText: 'Unbekannt',
      deadlineIso: null,
      postAgeHint: '',
      status: 'unknown',
      statusSummary: 'Ohne Gemini API-Key können Screenshots nicht direkt ausgelesen werden.',
      tagCount: 0,
      requiresDmShare: false,
      dmShareCount: 0,
      requiresStory: false,
      storyIsOptional: false,
      detectedQuestion: null,
      profileMatchNote: null,
      commentBodies: [],
      tasks: [],
      sourceEngine: 'local-fallback',
    };
  }

  const looksLikeGiveaway =
    /(gewinnspiel|giveaway|verlos(?:en|ung)|zu gewinnen|lostopf|teilnahmeschluss|adventskalender|extralos)/i.test(
      lower,
    );

  if (!looksLikeGiveaway) {
    return {
      isGiveaway: false,
      notGiveawayReason:
        'Im eingefügten Text wurden keine typischen Gewinnspiel-Hinweise (z. B. Gewinnspiel, Verlosung, Lostopf) gefunden.',
      organizerHandle: extractHandles(text)[0] ?? '',
      coHostHandles: [],
      prize: 'Kein Gewinnspiel erkannt',
      deadlineText: '—',
      deadlineIso: null,
      postAgeHint: '',
      status: 'unknown',
      statusSummary: 'Vermutlich ein normaler Beitrag.',
      tagCount: 0,
      requiresDmShare: false,
      dmShareCount: 0,
      requiresStory: false,
      storyIsOptional: false,
      detectedQuestion: null,
      profileMatchNote: null,
      commentBodies: [],
      tasks: [],
      sourceEngine: 'local-fallback',
    };
  }

  const handles = extractHandles(text);
  const organizerHandle = handles[0] ?? '';
  const coHostHandles = handles.slice(1, 4);

  const prizeMatch =
    text.match(/verlost\s+([^.!?\n]{4,90})/i) ||
    text.match(/gewinne(?::|n sie|t)?\s+([^.!?\n]{4,90})/i) ||
    text.match(/gewinn:\s*([^.!?\n]{4,90})/i);
  const prize = prizeMatch
    ? prizeMatch[1].replace(/\s+im wert.*$/i, '').trim()
    : 'Gewinn laut Post-Beschreibung';

  const deadline = parseGermanDeadline(text, now);

  const tagMatch =
    text.match(/(?:markier\w*|tagg?\w*|verlink\w*)[^\n.]{0,35}?(\d+|ein(?:en|e)?|zwei|drei|vier|fünf)\s+(?:freund|person|buddy|buddies|leute|mensch)/i) ||
    text.match(/(\d+|ein(?:en|e)?|zwei|drei|vier)\s+(?:freund|person|buddy|buddies)[^\n.]{0,25}?(?:markier\w*|tagg?\w*|verlink\w*)/i);
  const tagCount = tagMatch
    ? parseWordOrDigit(tagMatch[1])
    : /(?:markier\w*|tagg?\w*|verlink\w*)/i.test(lower)
      ? 1
      : 0;

  const requiresFollow = /(?:folge|folgen|follow)/i.test(lower);
  const requiresLike = /(?:like|liken|gefällt mir|herz)/i.test(lower);
  const requiresSave = /(?:speicher|save|merk)/i.test(lower);
  const requiresStory = /(?:story|stories)/i.test(lower);
  const storyIsOptional =
    requiresStory && /(?:extralos|extra-los|zusatzlos|optional|freiwillig|doppelte chance|bonuschance)/i.test(lower);
  const requiresDmShare = /(?:per dm|direktnachricht|an (?:\d+|ein(?:en|e)?|zwei) freund\w* senden|schicken|weiterleiten)/i.test(
    lower,
  );
  const dmMatch = text.match(/(?:sende|schick\w*|teil\w*)[^\n.]{0,25}?(\d+|ein(?:en|e)?|zwei)\s+freund/i);
  const dmShareCount = requiresDmShare ? (dmMatch ? parseWordOrDigit(dmMatch[1]) : 1) : 0;

  const { question, topic } = detectQuestionTopic(text);
  const { commentBodies, profileMatchNote } = buildQuestionComments(topic, profile, customHint);

  const tasks: GiveawayTask[] = [];
  if (requiresFollow) {
    tasks.push({
      id: 'task_follow',
      type: 'follow',
      label: organizerHandle ? `Account folgen (${organizerHandle})` : 'Veranstalter-Account folgen',
      targetHandles: handles,
      completed: false,
    });
  }
  if (requiresLike) {
    tasks.push({
      id: 'task_like',
      type: 'like',
      label: 'Beitrag liken',
      completed: false,
    });
  }
  if (requiresSave) {
    tasks.push({
      id: 'task_save',
      type: 'save',
      label: 'Beitrag speichern',
      completed: false,
    });
  }
  if (tagCount > 0 || question || /komment/i.test(lower)) {
    const parts: string[] = [];
    if (question) parts.push('Frage beantworten');
    if (tagCount > 0) parts.push(`${tagCount} ${tagCount === 1 ? 'Freund' : 'Freunde'} markieren`);
    tasks.push({
      id: 'task_comment',
      type: 'comment',
      label: parts.length > 0 ? `Kommentieren: ${parts.join(' + ')}` : 'Kommentar schreiben',
      completed: false,
    });
  }
  if (requiresDmShare) {
    tasks.push({
      id: 'task_dm',
      type: 'dm_share',
      label: `Beitrag an ${dmShareCount} ${dmShareCount === 1 ? 'Freund' : 'Freunde'} per DM senden`,
      completed: false,
    });
  }
  if (requiresStory) {
    tasks.push({
      id: 'task_story',
      type: 'story',
      label: storyIsOptional ? 'Optional (Extralos): In deiner Story teilen' : 'Beitrag in deiner Story teilen',
      detail: organizerHandle ? `Markierung: ${organizerHandle}` : undefined,
      optional: storyIsOptional,
      completed: false,
    });
  }

  return {
    isGiveaway: true,
    organizerHandle,
    coHostHandles,
    prize,
    deadlineText: deadline.deadlineText,
    deadlineIso: deadline.deadlineIso,
    postAgeHint: '',
    status: deadline.status,
    statusSummary: deadline.statusSummary,
    tagCount,
    requiresDmShare,
    dmShareCount,
    requiresStory,
    storyIsOptional,
    detectedQuestion: question,
    profileMatchNote,
    commentBodies,
    tasks,
    sourceEngine: 'local-fallback',
  };
}
