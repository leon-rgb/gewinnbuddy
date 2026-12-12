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
import { isNativeAndroid, nativeGeminiHttpRequest } from './nativeShare';
import { createId, DEFAULT_GEMINI_MODEL, FALLBACK_GEMINI_MODELS } from './storage';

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
5. FRAGEN, RÄTSEL, AKTIEN & KOMMENTAR-ANTWORTEN (SEHR WICHTIG!):
   - Erkenne, ob im Kommentar eine Frage beantwortet, ein Rätsel gelöst, eine Aktie/ein Unternehmen genannt oder eine Auswahl getroffen werden muss.
   - RÄTSEL, WISSENSFRAGEN & AKTIEN/UNTERNEHMEN (z. B. Trade Republic, Marken, Adventskalender):
     * Prüfe genau, ob ein bestimmtes Unternehmen, eine Aktie, Marke, Zahl oder ein Emoji-Rätsel gesucht wird („Welches Unternehmen suchen wir?“, „Welche Aktie passt zum Text?“).
     * Gibt es aus den Hinweisen eine eindeutige richtige Lösung, löse sie sachlich korrekt und nenne genau dieses Unternehmen / diese Aktie / diese Lösung in allen 3 Kommentar-Vorschlägen (leicht unterschiedlich formuliert).
     * Wird offen nach einer passenden Aktie oder Firma zu einem Thema im Text gefragt (z. B. Kaffee, Weihnachten, KI, Gaming), wähle 3 verschiedene, real börsennotierte und bekannte Unternehmen/Aktien (z. B. NVIDIA, Starbucks, Apple, LVMH, Coca-Cola, Nintendo — passend zum Text!).
     * Verlangt der Post ein bestimmtes Format (z. B. „Kommentiere nur den Namen“ oder „nur ein Emoji“), halte dich exakt daran.
   - PERSÖNLICHE FRAGEN & LEERER STECKBRIEF (Steckbrief ist komplett optional!):
     * Nutze den Steckbrief, wenn er ausgefüllt ist und zur Frage passt.
     * Ist der Steckbrief leer oder enthält nichts zur konkreten Frage (z. B. Lieblingsessen, Urlaub, Film, Lieblingsprodukt), DENKE DIR SELBST sofort 3 konkrete, abwechslungsreiche und sympathische deutsche Antworten aus (z. B. Variante 1: Pizza, Variante 2: Pasta, Variante 3: Tiramisu) — niemals Platzhalter wie [Lieblingsessen] oder [Aktie] schreiben und niemals bemängeln, dass der Steckbrief leer ist!
   - Schreibe in "profileMatchNote" kurz die Herleitung (z. B. „Rätsel gelöst: NVIDIA“, „Passende Aktien zum Post-Thema gewählt“ oder „Passend zum Post ausgedacht (Steckbrief leer)“).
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

  const hasAnyProfileInfo = Boolean(
    profile.favoriteFood.trim() ||
      profile.travelDestinations.trim() ||
      profile.hobbies.trim() ||
      profile.styleAndColors.trim() ||
      profile.aboutMeNotes.trim(),
  );

  return `Aktuelles Datum & Uhrzeit (Europe/Berlin): ${dateCtx.german} (ISO: ${dateCtx.iso})

PERSÖNLICHER STECKBRIEF DES NUTZERS${hasAnyProfileInfo ? '' : ' (leer — denke dir automatisch passende, natürliche und konkrete Antworten zum Post aus!)'}:
- Lieblingsessen & Drinks: ${profile.favoriteFood || '(nicht ausgefüllt — bei Bedarf selbst was Passendes ausdenken)'}
- Bevorzugte Reiseziele: ${profile.travelDestinations || '(nicht ausgefüllt — bei Bedarf selbst was Passendes ausdenken)'}
- Hobbys & Interessen: ${profile.hobbies || '(nicht ausgefüllt — bei Bedarf selbst was Passendes ausdenken)'}
- Stil & Lieblingsfarben: ${profile.styleAndColors || '(nicht ausgefüllt — bei Bedarf selbst was Passendes ausdenken)'}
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

async function sendGeminiHttp(params: {
  method: 'GET' | 'POST';
  path: string;
  apiKey: string;
  body?: string;
}): Promise<{ status: number; body: string; networkError: string }> {
  const cleanKey = params.apiKey.replace(/\s+/g, '');

  if (isNativeAndroid()) {
    const nativeRes = await nativeGeminiHttpRequest({
      method: params.method,
      path: params.path,
      apiKey: cleanKey,
      body: params.body,
    });
    if (nativeRes) {
      return nativeRes;
    }
  }

  try {
    const response = await fetch(`https://generativelanguage.googleapis.com${params.path}`, {
      method: params.method,
      headers: {
        ...(params.method === 'POST' ? { 'Content-Type': 'application/json' } : {}),
        'x-goog-api-key': cleanKey,
      },
      ...(params.method === 'POST' ? { body: params.body } : {}),
    });
    const text = await response.text();
    return { status: response.status, body: text, networkError: '' };
  } catch (err) {
    const msg = err instanceof Error ? err.message : 'Unbekannter Netzwerkfehler';
    return { status: 0, body: '', networkError: msg };
  }
}

function parseGoogleErrorMessage(status: number, body: string, networkError: string): string {
  if (status === 0) {
    return networkError || 'Netzwerkverbindung blockiert oder offline';
  }
  try {
    const parsed = JSON.parse(body) as { error?: { message?: string; status?: string } };
    if (parsed?.error?.message) {
      return parsed.error.message;
    }
  } catch {
    // Ignore non-JSON body
  }
  return `HTTP ${status}`;
}

async function callGeminiEndpoint(params: {
  apiKey: string;
  model: GeminiModel;
  parts: Array<Record<string, unknown>>;
  systemInstruction: string;
  responseMimeType?: string;
  maxOutputTokens?: number;
}): Promise<{ ok: boolean; status: number; text?: string; errorMessage?: string }> {
  const path = `/v1beta/models/${encodeURIComponent(params.model)}:generateContent`;
  const payload = JSON.stringify({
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
      maxOutputTokens: params.maxOutputTokens ?? 4096,
      ...(params.responseMimeType ? { responseMimeType: params.responseMimeType } : {}),
    },
  });

  const http = await sendGeminiHttp({
    method: 'POST',
    path,
    apiKey: params.apiKey,
    body: payload,
  });

  if (http.status < 200 || http.status >= 300) {
    return {
      ok: false,
      status: http.status,
      errorMessage: parseGoogleErrorMessage(http.status, http.body, http.networkError),
    };
  }

  let data: {
    candidates?: Array<{
      content?: { parts?: Array<{ text?: string; thought?: boolean }> };
    }>;
  };
  try {
    data = JSON.parse(http.body) as typeof data;
  } catch {
    return { ok: false, status: 500, errorMessage: 'Ungültige JSON-Antwort von Gemini.' };
  }

  const text = data.candidates?.[0]?.content?.parts
    ?.filter((part) => !part.thought)
    .map((part) => part.text ?? '')
    .join('')
    .trim();

  if (!text) {
    return { ok: false, status: 500, errorMessage: 'Leere Antwort von Gemini erhalten.' };
  }

  return { ok: true, status: http.status, text };
}

export async function listAvailableGeminiModels(apiKey: string): Promise<{
  ok: boolean;
  status: number;
  models: string[];
  errorMessage?: string;
}> {
  const cleanKey = apiKey.replace(/\s+/g, '');
  if (!cleanKey) {
    return { ok: false, status: 400, models: [], errorMessage: 'API-Key fehlt.' };
  }

  const http = await sendGeminiHttp({
    method: 'GET',
    path: '/v1beta/models?pageSize=100',
    apiKey: cleanKey,
  });

  if (http.status < 200 || http.status >= 300) {
    return {
      ok: false,
      status: http.status,
      models: [],
      errorMessage: parseGoogleErrorMessage(http.status, http.body, http.networkError),
    };
  }

  try {
    const parsed = JSON.parse(http.body) as {
      models?: Array<{
        name?: string;
        supportedGenerationMethods?: string[];
      }>;
    };

    const rawNames = (parsed.models ?? [])
      .filter((m) => m.supportedGenerationMethods?.includes('generateContent'))
      .map((m) => (m.name ?? '').replace(/^models\//, ''))
      .filter(Boolean)
      .filter((name) => {
        const lower = name.toLowerCase();
        return (
          !lower.includes('-tts') &&
          !lower.includes('-image') &&
          !lower.includes('embedding') &&
          !lower.includes('live') &&
          !lower.startsWith('veo') &&
          !lower.startsWith('imagen') &&
          lower !== 'aqa'
        );
      });

    const preferredOrder = new Map<string, number>(
      FALLBACK_GEMINI_MODELS.map((id, idx) => [id, idx]),
    );

    const sorted = [...new Set(rawNames)].sort((a, b) => {
      const pa = preferredOrder.get(a);
      const pb = preferredOrder.get(b);
      if (pa !== undefined && pb !== undefined) return pa - pb;
      if (pa !== undefined) return -1;
      if (pb !== undefined) return 1;

      const aIsFlash = /flash|hydrogen/i.test(a) ? 0 : 1;
      const bIsFlash = /flash|hydrogen/i.test(b) ? 0 : 1;
      if (aIsFlash !== bIsFlash) return aIsFlash - bIsFlash;
      return b.localeCompare(a);
    });

    return { ok: true, status: http.status, models: sorted };
  } catch {
    return { ok: false, status: 500, models: [], errorMessage: 'Modellliste nicht lesbar.' };
  }
}

function shouldTryFallbackModel(status: number, rawMessage?: string): boolean {
  if (status === 404 || status === 429 || status === 503) return true;
  if (status === 403 && rawMessage && /model|deprecated|no longer available/i.test(rawMessage)) {
    return true;
  }
  return false;
}

function isInvalidApiKeyError(status: number, rawMessage?: string): boolean {
  if (status === 400 && rawMessage && /api key/i.test(rawMessage)) return true;
  if (status === 401) return true;
  if (status === 403 && rawMessage && /api_key|api key invalid|unregistered callers/i.test(rawMessage)) {
    return true;
  }
  return false;
}

function mapGeminiErrorMessage(status: number, rawMessage?: string): string {
  const detail = rawMessage ? ` [HTTP ${status}: ${rawMessage}]` : ` [HTTP ${status}]`;

  if (status === 0) {
    return `Netzwerkfehler — bitte Internetverbindung auf dem Handy prüfen (${rawMessage || 'Verbindung fehlgeschlagen'}).`;
  }
  if (rawMessage && rawMessage.includes('FREE_TIER_VERIFICATION_REQUIRED')) {
    return `Google verlangt in AI Studio eine kurze Konto-/Geräte-Verifizierung für das Free Tier.${detail}`;
  }
  if (isInvalidApiKeyError(status, rawMessage)) {
    return `Der Gemini API-Key ist ungültig oder wurde widerrufen. Bitte unter „Steckbrief“ prüfen.${detail}`;
  }
  if (status === 403) {
    return `Zugriff von Google abgelehnt — prüfe in AI Studio, ob der Key aktiv und für die Gemini API freigegeben ist.${detail}`;
  }
  if (status === 429) {
    return `Kostenloses Gemini-Minutenlimit erreicht — kurz warten und erneut tippen.${detail}`;
  }
  if (status === 404) {
    return `Kein kompatibles Gemini-Modell für diesen Key gefunden.${detail}`;
  }
  return `Gemini-Anfrage fehlgeschlagen.${detail}`;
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
  const cleanKey = apiKey.replace(/\s+/g, '');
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
  const candidates = [...new Set([model || DEFAULT_GEMINI_MODEL, ...FALLBACK_GEMINI_MODELS])];

  let result: { ok: boolean; status: number; text?: string; errorMessage?: string } | null = null;
  let sawModelMiss = false;

  for (const candidate of candidates) {
    result = await callGeminiEndpoint({
      apiKey: cleanKey,
      model: candidate,
      parts,
      systemInstruction,
      responseMimeType: 'application/json',
    });
    if (result.ok) break;
    if (result.status === 404) sawModelMiss = true;
    if (!shouldTryFallbackModel(result.status, result.errorMessage)) break;
  }

  if ((!result || !result.ok) && sawModelMiss) {
    const discovered = await listAvailableGeminiModels(cleanKey);
    if (discovered.ok) {
      for (const liveModel of discovered.models.slice(0, 3)) {
        if (candidates.includes(liveModel)) continue;
        result = await callGeminiEndpoint({
          apiKey: cleanKey,
          model: liveModel,
          parts,
          systemInstruction,
          responseMimeType: 'application/json',
        });
        if (result.ok || !shouldTryFallbackModel(result.status, result.errorMessage)) {
          break;
        }
      }
    }
  }

  if (!result || !result.ok || !result.text) {
    throw new Error(
      mapGeminiErrorMessage(result?.status ?? 0, result?.errorMessage),
    );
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
): Promise<{
  ok: boolean;
  message: string;
  resolvedModel?: string;
  availableModels?: string[];
}> {
  const cleanKey = apiKey.replace(/\s+/g, '');
  if (!cleanKey) {
    return { ok: false, message: 'Bitte zuerst einen Google Gemini API-Key einfügen.' };
  }

  const targetModel = model?.trim() || DEFAULT_GEMINI_MODEL;
  const firstRes = await callGeminiEndpoint({
    apiKey: cleanKey,
    model: targetModel,
    parts: [{ text: 'Antworte nur mit: OK' }],
    systemInstruction: 'Antworte kurz mit OK.',
    maxOutputTokens: 256,
  });

  if (firstRes.ok) {
    return {
      ok: true,
      resolvedModel: targetModel,
      message: `Verbindung erfolgreich (${targetModel} antwortet).`,
    };
  }

  if (isInvalidApiKeyError(firstRes.status, firstRes.errorMessage) || firstRes.status === 0) {
    return {
      ok: false,
      message: mapGeminiErrorMessage(firstRes.status, firstRes.errorMessage),
    };
  }

  // Try live model discovery + active fallbacks
  const discovered = await listAvailableGeminiModels(cleanKey);
  const candidatesToTry = [
    ...new Set([
      ...(discovered.ok ? discovered.models : []),
      ...FALLBACK_GEMINI_MODELS,
    ]),
  ]
    .filter((id) => id !== targetModel)
    .slice(0, 4);

  let lastRes = firstRes;
  for (const candidate of candidatesToTry) {
    const attempt = await callGeminiEndpoint({
      apiKey: cleanKey,
      model: candidate,
      parts: [{ text: 'Antworte nur mit: OK' }],
      systemInstruction: 'Antworte kurz mit OK.',
      maxOutputTokens: 256,
    });
    if (attempt.ok) {
      return {
        ok: true,
        resolvedModel: candidate,
        availableModels: discovered.models,
        message: `Verbindung erfolgreich! Modell „${candidate}“ antwortet (automatisch ausgewählt).`,
      };
    }
    lastRes = attempt;
    if (isInvalidApiKeyError(attempt.status, attempt.errorMessage) || attempt.status === 0) {
      break;
    }
  }

  return {
    ok: false,
    availableModels: discovered.models,
    message: mapGeminiErrorMessage(lastRes.status, lastRes.errorMessage),
  };
}
