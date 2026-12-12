import type {
  GeminiModel,
  GiveawayAnalysis,
  GiveawayStatus,
  GiveawayTask,
  GiveawayTaskType,
  UploadedImage,
  UserProfile,
} from '../types';
import { normalizeHandle } from './friends';
import { createId } from './storage';

interface RawGeminiPayload {
  isGiveaway?: boolean;
  notGiveawayReason?: string;
  organizerHandle?: string;
  coHostHandles?: string[];
  prize?: string;
  deadlineText?: string;
  deadlineIso?: string | null;
  postAgeHint?: string;
  status?: string;
  statusSummary?: string;
  tagCount?: number;
  requiresDmShare?: boolean;
  dmShareCount?: number;
  requiresStory?: boolean;
  storyIsOptional?: boolean;
  detectedQuestion?: string | null;
  profileMatchNote?: string | null;
  commentBodies?: string[];
  tasks?: Array<{
    type?: string;
    label?: string;
    detail?: string;
    optional?: boolean;
  }>;
}

const VALID_TASK_TYPES = new Set<GiveawayTaskType>([
  'follow',
  'like',
  'save',
  'comment',
  'story',
  'dm_share',
  'extra',
]);

function stripJsonFences(raw: string): string {
  return raw
    .trim()
    .replace(/^```(?:json)?\s*/i, '')
    .replace(/```\s*$/i, '')
    .trim();
}

function stripInjectedHandles(body: string): string {
  return body
    .replace(/@[A-Za-z0-9._]+/g, '')
    .replace(/\{\{TAGS\}\}/g, '')
    .replace(/\s{2,}/g, ' ')
    .trim();
}

function formatBerlinDateContext(now: Date): { german: string; iso: string } {
  const formatter = new Intl.DateTimeFormat('de-DE', {
    timeZone: 'Europe/Berlin',
    weekday: 'long',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });
  return {
    german: formatter.format(now),
    iso: now.toISOString(),
  };
}

function buildSystemInstruction(): string {
  return `Du bist GewinnBuddy, ein präziser deutschsprachiger Instagram-Gewinnspiel-Analyst.
Du erhältst Screenshots eines Instagram-Posts/Reels und/oder den Text des Beitrags sowie das aktuelle Datum/Uhrzeit und den persönlichen Steckbrief des Nutzers.

DEINE AUFGABEN:
1. Prüfe zuerst, ob es sich wirklich um ein Gewinnspiel / Giveaway / Verlosung / Adventskalender-Türchen handelt.
2. Prüfe sorgfältig die Laufzeit anhand des heutigen Datums (Europe/Berlin):
   - Lies explizite Enddaten (z. B. "bis 20.12.", "Teilnahmeschluss 18.12.2026 23:59", "nur heute im Adventskalender").
   - Achte auch auf sichtbare Beitrags-Altersangaben im Screenshot (z. B. "vor 3 Wochen", "vor 2 Monaten", "18. November"). Wenn der Post "bis Sonntag" schreibt, aber der Screenshot "vor 3 Wochen" zeigt, ist das Gewinnspiel ABGELAUFEN ("expired")!
   - Wenn das Ende in weniger als 24 Stunden bevorsteht -> "ending_soon".
   - Wenn kein Datum erkennbar ist -> "unknown".
3. Extrahiere alle Teilnahmebedingungen als konkrete Aufgaben (follow, like, save, comment, story, dm_share, extra). Markiere Extralos-Bedingungen (z. B. "Extralos: Story teilen") mit "optional": true.
4. Bestimme "tagCount": wie viele Freunde man in den Kommentaren markieren muss (0 wenn keine Freunde verlangt werden). Bestimme "requiresDmShare" und "dmShareCount" (wenn per DM/Nachricht an Freunde gesendet werden soll).
5. FRAGEN & KOMMENTAR-ANTWORTEN (SEHR WICHTIG!):
   - Erkenne, ob im Kommentar eine Frage beantwortet oder eine Auswahl getroffen werden muss (z. B. "Was isst du am liebsten?", "Wohin würdest du reisen?", "Welches Produkt gefällt dir besser: A oder B?", "Verrate uns deinen Lieblingsfilm").
   - Beantworte diese Frage authentisch, natürlich und menschlich auf Deutsch mithilfe des Steckbriefs!
   - Wenn der Steckbrief zur konkreten Frage (z. B. Lieblingsfilm oder Auswahl A vs. B im Bild) nichts enthält, wähle anhand des Bildes/Kontexts eine realistische, sympathische Antwort und erkläre das kurz in "profileMatchNote".
   - Wenn ein "customHint" (Wunsch-Stichwort des Nutzers) angegeben ist, baue dieses Stichwort verbindlich in alle 3 Kommentar-Vorschläge ein.
   - WICHTIG: Schreibe in "commentBodies" KEINE @Accountnamen und KEINE @Platzhalter! Die echten @Freunde werden von unserer App deterministisch angehängt.
   - Formuliere 3 abwechslungsreiche, lockere, echte Kommentare (keine steifen Bot-Floskeln wie "Ich möchte gerne gewinnen!").

Gib AUSSCHLIESSLICH gültiges JSON im folgenden Schema zurück:
{
  "isGiveaway": boolean,
  "notGiveawayReason": string,
  "organizerHandle": string,
  "coHostHandles": string[],
  "prize": string,
  "deadlineText": string,
  "deadlineIso": string | null,
  "postAgeHint": string,
  "status": "active" | "ending_soon" | "expired" | "unknown",
  "statusSummary": string,
  "tagCount": number,
  "requiresDmShare": boolean,
  "dmShareCount": number,
  "requiresStory": boolean,
  "storyIsOptional": boolean,
  "detectedQuestion": string | null,
  "profileMatchNote": string | null,
  "commentBodies": string[],
  "tasks": [
    { "type": "follow" | "like" | "save" | "comment" | "story" | "dm_share" | "extra", "label": string, "detail": string, "optional": boolean }
  ]
}`;
}

function buildUserPrompt(params: {
  captionText: string;
  profile: UserProfile;
  customHint?: string;
  now: Date;
}): string {
  const { captionText, profile, customHint, now } = params;
  const dateCtx = formatBerlinDateContext(now);
  const toneLabels: Record<UserProfile['tone'], string> = {
    casual: 'locker & freundlich (Alltags-Deutsch)',
    short: 'kurz & knackig (1 kurzer Satz)',
    enthusiastic: 'begeistert & herzlich',
  };
  const emojiLabels: Record<UserProfile['emojiLevel'], string> = {
    none: 'keine Emojis',
    subtle: 'maximal 1 passendes Emoji am Ende',
    normal: '2–3 passende Emojis',
  };

  return `Aktuelles Datum & Uhrzeit (Europe/Berlin): ${dateCtx.german} (ISO: ${dateCtx.iso})

PERSÖNLICHER STECKBRIEF DES NUTZERS:
- Lieblingsessen & Drinks: ${profile.favoriteFood || '(nicht ausgefüllt)'}
- Bevorzugte Reiseziele: ${profile.travelDestinations || '(nicht ausgefüllt)'}
- Hobbys & Interessen: ${profile.hobbies || '(nicht ausgefüllt)'}
- Stil & Lieblingsfarben: ${profile.styleAndColors || '(nicht ausgefüllt)'}
- Weitere Infos: ${profile.aboutMeNotes || '(nicht ausgefüllt)'}
- Gewünschter Tonfall: ${toneLabels[profile.tone]}
- Emoji-Stil: ${emojiLabels[profile.emojiLevel]}
${customHint?.trim() ? `\nWUNSCH-ANTWORT / STICHWORT DES NUTZERS FÜR DEN KOMMENTAR: "${customHint.trim()}"\n` : ''}
${captionText.trim() ? `\nEINGEFÜGTER POST-TEXT / LINK:\n${captionText.trim()}\n` : '\n(Kein separater Text eingefügt — bitte alles direkt aus dem/den Screenshot(s) lesen.)\n'}`;
}

function normalizeStatusWithDeadline(
  rawStatus: string | undefined,
  deadlineIso: string | null | undefined,
  now: Date,
): GiveawayStatus {
  if (deadlineIso) {
    const parsed = new Date(deadlineIso);
    if (!Number.isNaN(parsed.getTime())) {
      const diffMs = parsed.getTime() - now.getTime();
      if (diffMs < 0) return 'expired';
      if (diffMs <= 24 * 60 * 60 * 1000) return 'ending_soon';
      if (rawStatus === 'expired') return 'expired';
      return 'active';
    }
  }

  if (
    rawStatus === 'active' ||
    rawStatus === 'ending_soon' ||
    rawStatus === 'expired' ||
    rawStatus === 'unknown'
  ) {
    return rawStatus;
  }
  return 'unknown';
}

function normalizeGeminiPayload(raw: RawGeminiPayload, now: Date): GiveawayAnalysis {
  const organizerHandle = normalizeHandle(raw.organizerHandle ?? '');
  const coHostHandles = (raw.coHostHandles ?? [])
    .map((h) => normalizeHandle(h))
    .filter((h) => Boolean(h) && h.toLowerCase() !== organizerHandle.toLowerCase());

  const deadlineIso = raw.deadlineIso && !Number.isNaN(Date.parse(raw.deadlineIso)) ? raw.deadlineIso : null;
  const status = normalizeStatusWithDeadline(raw.status, deadlineIso, now);

  const tagCount = Math.max(0, Math.min(10, Math.round(Number(raw.tagCount) || 0)));
  const dmShareCount = Math.max(
    0,
    Math.min(5, Math.round(Number(raw.dmShareCount) || (raw.requiresDmShare ? 1 : 0))),
  );

  const tasks: GiveawayTask[] = (raw.tasks ?? [])
    .filter((t) => Boolean(t?.label?.trim()))
    .map((t) => {
      const candidateType = (t.type ?? 'extra') as GiveawayTaskType;
      const type: GiveawayTaskType = VALID_TASK_TYPES.has(candidateType) ? candidateType : 'extra';
      return {
        id: createId('task'),
        type,
        label: String(t.label).trim(),
        detail: t.detail ? String(t.detail).trim() : undefined,
        optional: Boolean(t.optional),
        targetHandles:
          type === 'follow' && organizerHandle
            ? [organizerHandle, ...coHostHandles]
            : undefined,
        completed: false,
      };
    });

  const cleanComments = (raw.commentBodies ?? [])
    .map((c) => stripInjectedHandles(String(c)))
    .filter(Boolean)
    .slice(0, 3);

  if (raw.isGiveaway !== false && cleanComments.length === 0) {
    cleanComments.push('Mega schönes Gewinnspiel, da mache ich super gerne mit!');
  }

  return {
    isGiveaway: raw.isGiveaway !== false,
    notGiveawayReason: raw.notGiveawayReason ? String(raw.notGiveawayReason).trim() : undefined,
    organizerHandle,
    coHostHandles,
    prize: raw.prize?.trim() || 'Gewinn laut Post',
    deadlineText: raw.deadlineText?.trim() || 'Nicht eindeutig genannt',
    deadlineIso,
    postAgeHint: raw.postAgeHint?.trim() || '',
    status,
    statusSummary:
      raw.statusSummary?.trim() ||
      (status === 'expired'
        ? 'Teilnahmeschluss abgelaufen.'
        : status === 'ending_soon'
          ? 'Endet innerhalb der nächsten 24 Stunden.'
          : status === 'active'
            ? 'Gewinnspiel läuft noch.'
            : 'Laufzeit im Post prüfen.'),
    tagCount,
    requiresDmShare: Boolean(raw.requiresDmShare) || dmShareCount > 0,
    dmShareCount,
    requiresStory: Boolean(raw.requiresStory),
    storyIsOptional: Boolean(raw.storyIsOptional),
    detectedQuestion: raw.detectedQuestion?.trim() || null,
    profileMatchNote: raw.profileMatchNote?.trim() || null,
    commentBodies: cleanComments,
    tasks,
    sourceEngine: 'gemini',
  };
}

async function callGeminiEndpoint(params: {
  apiKey: string;
  model: GeminiModel;
  parts: Array<Record<string, unknown>>;
  systemInstruction: string;
  responseMimeType?: string;
  maxOutputTokens?: number;
  temperature?: number;
}): Promise<{ ok: boolean; status: number; text?: string; errorMessage?: string }> {
  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(params.model)}:generateContent`;

  const response = await fetch(endpoint, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'x-goog-api-key': params.apiKey.trim(),
    },
    body: JSON.stringify({
      systemInstruction: {
        parts: [{ text: params.systemInstruction }],
      },
      contents: [
        {
          role: 'user',
          parts: params.parts,
        },
      ],
      generationConfig: {
        temperature: params.temperature ?? 0.45,
        maxOutputTokens: params.maxOutputTokens ?? 1400,
        ...(params.responseMimeType ? { responseMimeType: params.responseMimeType } : {}),
      },
    }),
  });

  if (!response.ok) {
    let apiError = `HTTP ${response.status}`;
    try {
      const errJson = (await response.json()) as { error?: { message?: string } };
      if (errJson?.error?.message) {
        apiError = errJson.error.message;
      }
    } catch {
      // Keep status error
    }
    return { ok: false, status: response.status, errorMessage: apiError };
  }

  const data = (await response.json()) as {
    candidates?: Array<{
      content?: { parts?: Array<{ text?: string }> };
    }>;
  };

  const text = data.candidates?.[0]?.content?.parts
    ?.map((part) => part.text ?? '')
    .join('')
    .trim();

  if (!text) {
    return { ok: false, status: 500, errorMessage: 'Leere Antwort von Gemini erhalten.' };
  }

  return { ok: true, status: response.status, text };
}

function mapGeminiErrorMessage(status: number, rawMessage?: string): string {
  if (status === 400 && rawMessage?.toLowerCase().includes('api key')) {
    return 'Der Gemini API-Key ist ungültig. Bitte unter „Steckbrief“ prüfen.';
  }
  if (status === 401 || status === 403) {
    return 'Zugriff abgelehnt (API-Key ungültig oder gesperrt). Bitte unter „Steckbrief“ prüfen.';
  }
  if (status === 429) {
    return 'Kostenloses Gemini-Minutenlimit kurz erreicht — bitte 10–20 Sekunden warten und erneut tippen.';
  }
  if (status === 404) {
    return 'Gewähltes Gemini-Modell nicht verfügbar. Bitte unter „Steckbrief“ auf „gemini-2.5-flash“ stellen.';
  }
  return `Gemini-Anfrage fehlgeschlagen (${rawMessage ?? `Fehler ${status}`}).`;
}

export async function analyzeWithGemini(params: {
  apiKey: string;
  model: GeminiModel;
  images: UploadedImage[];
  captionText: string;
  profile: UserProfile;
  customHint?: string;
  now?: Date;
}): Promise<GiveawayAnalysis> {
  const { apiKey, model, images, captionText, profile, customHint, now = new Date() } = params;
  const cleanKey = apiKey.trim();
  if (!cleanKey) {
    throw new Error('Kein Gemini API-Key hinterlegt.');
  }

  const parts: Array<Record<string, unknown>> = images.slice(0, 3).map((img) => ({
    inline_data: {
      mime_type: img.mimeType,
      data: img.base64,
    },
  }));
  parts.push({
    text: buildUserPrompt({ captionText, profile, customHint, now }),
  });

  const systemInstruction = buildSystemInstruction();
  let result = await callGeminiEndpoint({
    apiKey: cleanKey,
    model,
    parts,
    systemInstruction,
    responseMimeType: 'application/json',
  });

  // Fallback once to flash-lite on 404/429/503 if primary model wasn't already flash-lite
  if (
    !result.ok &&
    model !== 'gemini-2.5-flash-lite' &&
    (result.status === 404 || result.status === 429 || result.status === 503)
  ) {
    result = await callGeminiEndpoint({
      apiKey: cleanKey,
      model: 'gemini-2.5-flash-lite',
      parts,
      systemInstruction,
      responseMimeType: 'application/json',
    });
  }

  if (!result.ok || !result.text) {
    throw new Error(mapGeminiErrorMessage(result.status, result.errorMessage));
  }

  let parsed: RawGeminiPayload;
  try {
    parsed = JSON.parse(stripJsonFences(result.text)) as RawGeminiPayload;
  } catch {
    throw new Error('Gemini hat kein gültiges JSON geliefert. Bitte erneut versuchen.');
  }

  return normalizeGeminiPayload(parsed, now);
}

export async function testGeminiConnection(
  apiKey: string,
  model: GeminiModel,
): Promise<{ ok: boolean; message: string }> {
  const cleanKey = apiKey.trim();
  if (!cleanKey) {
    return { ok: false, message: 'Bitte zuerst einen Google Gemini API-Key einfügen.' };
  }

  try {
    const res = await callGeminiEndpoint({
      apiKey: cleanKey,
      model,
      parts: [{ text: 'Antworte nur mit: OK' }],
      systemInstruction: 'Antworte kurz mit OK.',
      maxOutputTokens: 16,
      temperature: 0,
    });

    if (!res.ok) {
      return { ok: false, message: mapGeminiErrorMessage(res.status, res.errorMessage) };
    }
    return {
      ok: true,
      message: `Verbindung erfolgreich (${model} antwortet).`,
    };
  } catch {
    return {
      ok: false,
      message: 'Netzwerkfehler — bitte Internetverbindung auf dem Handy prüfen.',
    };
  }
}
