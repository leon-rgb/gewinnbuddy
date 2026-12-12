package com.leonrgb.gewinnbuddy;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Direct REST client calling Google Gemini Vision from the Android OverlayAssistService
 * and native HTTP bridge for the Capacitor WebView.
 */
public final class GeminiOverlayClient {

    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final List<String> FALLBACK_MODELS = Arrays.asList(
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "gemini-4-hydrogen",
        "gemini-3.6-flash",
        "gemini-3.1-flash-lite"
    );

    private static final Set<String> VALID_TASK_TYPES = new HashSet<>(
        Arrays.asList("follow", "like", "save", "comment", "story", "dm_share", "extra")
    );

    private GeminiOverlayClient() {}

    public static final class RawHttpResult {
        public final int status;
        public final String body;
        public final String networkError;

        public RawHttpResult(int status, String body, String networkError) {
            this.status = status;
            this.body = body == null ? "" : body;
            this.networkError = networkError == null ? "" : networkError;
        }
    }

    public static RawHttpResult performRawGeminiRequest(
        String method,
        String urlStr,
        String apiKey,
        String jsonBody
    ) {
        if (urlStr == null || !urlStr.startsWith("https://generativelanguage.googleapis.com/")) {
            return new RawHttpResult(0, "", "Ungültige Ziel-URL.");
        }

        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            String safeMethod = "GET".equalsIgnoreCase(method) ? "GET" : "POST";
            conn.setRequestMethod(safeMethod);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(35_000);
            conn.setRequestProperty("Accept", "application/json");
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                conn.setRequestProperty("x-goog-api-key", apiKey.trim());
            }

            if ("POST".equals(safeMethod)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] bytes = (jsonBody == null ? "{}" : jsonBody).getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }

            int status = conn.getResponseCode();
            InputStream stream = status >= 200 && status < 300
                ? conn.getInputStream()
                : conn.getErrorStream();
            String respText = readStream(stream);
            return new RawHttpResult(status, respText, "");
        } catch (Exception e) {
            String msg = e.getClass().getSimpleName() +
                (e.getMessage() != null ? (": " + e.getMessage()) : "");
            return new RawHttpResult(0, "", msg);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static OverlayLogic.OverlayAnalysis analyzeScreenshots(
        String apiKey,
        String model,
        List<String> base64Jpegs,
        JSONObject profile
    ) throws Exception {
        String cleanKey = apiKey == null ? "" : apiKey.replaceAll("\\s+", "");
        if (cleanKey.isEmpty()) {
            throw new IllegalStateException("Kein Gemini API-Key hinterlegt. Bitte in GewinnBuddy unter Steckbrief eintragen.");
        }
        if (base64Jpegs == null || base64Jpegs.isEmpty()) {
            throw new IllegalStateException("Kein Bildschirminhalt aufgenommen.");
        }

        String primaryModel = (model == null || model.trim().isEmpty()) ? DEFAULT_MODEL : model.trim();
        JSONArray parts = new JSONArray();
        int limit = Math.min(3, base64Jpegs.size());
        for (int i = 0; i < limit; i++) {
            JSONObject inline = new JSONObject();
            inline.put("mime_type", "image/jpeg");
            inline.put("data", base64Jpegs.get(i));
            JSONObject imgPart = new JSONObject();
            imgPart.put("inline_data", inline);
            parts.put(imgPart);
        }

        JSONObject textPart = new JSONObject();
        textPart.put("text", buildUserPrompt(profile));
        parts.put(textPart);

        Set<String> candidatesToTry = new LinkedHashSet<>();
        candidatesToTry.add(primaryModel);
        candidatesToTry.addAll(FALLBACK_MODELS);

        String sysInstruction = buildSystemInstruction();
        ApiResult lastResult = null;
        boolean saw404 = false;

        for (String candidate : candidatesToTry) {
            lastResult = callGemini(cleanKey, candidate, sysInstruction, parts);
            if (lastResult.ok) {
                break;
            }
            if (lastResult.status == 404) {
                saw404 = true;
            }
            if (!shouldFallback(lastResult.status)) {
                break;
            }
        }

        if ((lastResult == null || !lastResult.ok) && saw404) {
            List<String> liveModels = discoverGenerateContentModels(cleanKey);
            for (String liveModel : liveModels) {
                if (candidatesToTry.contains(liveModel)) continue;
                lastResult = callGemini(cleanKey, liveModel, sysInstruction, parts);
                if (lastResult.ok || !shouldFallback(lastResult.status)) {
                    break;
                }
            }
        }

        if (lastResult == null || !lastResult.ok || lastResult.text == null || lastResult.text.isEmpty()) {
            int st = lastResult != null ? lastResult.status : 0;
            String err = lastResult != null ? lastResult.errorMessage : "Unbekannter Fehler";
            throw new IllegalStateException(mapError(st, err));
        }

        JSONObject rawJson = new JSONObject(stripJsonFences(lastResult.text));
        return normalizeResponse(rawJson, System.currentTimeMillis());
    }

    private static boolean shouldFallback(int status) {
        return status == 404 || status == 429 || status == 503;
    }

    private static List<String> discoverGenerateContentModels(String apiKey) {
        List<String> discovered = new ArrayList<>();
        RawHttpResult res = performRawGeminiRequest(
            "GET",
            "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100",
            apiKey,
            null
        );
        if (res.status < 200 || res.status >= 300 || res.body.isEmpty()) {
            return discovered;
        }
        try {
            JSONObject root = new JSONObject(res.body);
            JSONArray models = root.optJSONArray("models");
            if (models == null) return discovered;
            for (int i = 0; i < models.length(); i++) {
                JSONObject m = models.optJSONObject(i);
                if (m == null) continue;
                String name = m.optString("name", "").replaceFirst("^models/", "");
                if (name.isEmpty()) continue;
                String lower = name.toLowerCase(Locale.ROOT);
                if (
                    lower.contains("-tts") ||
                    lower.contains("-image") ||
                    lower.contains("embedding") ||
                    lower.contains("live") ||
                    lower.startsWith("veo") ||
                    lower.startsWith("imagen") ||
                    lower.equals("aqa")
                ) {
                    continue;
                }
                JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                boolean supportsGenerate = false;
                if (methods != null) {
                    for (int j = 0; j < methods.length(); j++) {
                        if ("generateContent".equals(methods.optString(j, ""))) {
                            supportsGenerate = true;
                            break;
                        }
                    }
                }
                if (supportsGenerate) {
                    discovered.add(name);
                }
            }
        } catch (Exception ignored) {
            // Return whatever was parsed cleanly
        }
        return discovered;
    }

    private static class ApiResult {
        boolean ok;
        int status;
        String text;
        String errorMessage;
    }

    private static ApiResult callGemini(
        String apiKey,
        String model,
        String systemInstruction,
        JSONArray parts
    ) {
        ApiResult out = new ApiResult();
        try {
            String encodedModel = URLEncoder.encode(model, "UTF-8");
            String urlStr =
                "https://generativelanguage.googleapis.com/v1beta/models/" +
                encodedModel +
                ":generateContent";

            JSONObject sysPart = new JSONObject();
            sysPart.put("text", systemInstruction);
            JSONObject sysObj = new JSONObject();
            sysObj.put("parts", new JSONArray().put(sysPart));

            JSONObject contentObj = new JSONObject();
            contentObj.put("role", "user");
            contentObj.put("parts", parts);

            JSONObject genConfig = new JSONObject();
            genConfig.put("maxOutputTokens", 4096);
            genConfig.put("responseMimeType", "application/json");

            JSONObject body = new JSONObject();
            body.put("systemInstruction", sysObj);
            body.put("contents", new JSONArray().put(contentObj));
            body.put("generationConfig", genConfig);

            RawHttpResult raw = performRawGeminiRequest("POST", urlStr, apiKey, body.toString());
            out.status = raw.status;

            if (raw.status == 0) {
                out.ok = false;
                out.errorMessage = raw.networkError.isEmpty() ? "Netzwerkfehler" : raw.networkError;
                return out;
            }

            if (raw.status < 200 || raw.status >= 300) {
                out.ok = false;
                out.errorMessage = "HTTP " + raw.status;
                try {
                    JSONObject errJson = new JSONObject(raw.body);
                    JSONObject err = errJson.optJSONObject("error");
                    if (err != null && !err.optString("message", "").isEmpty()) {
                        out.errorMessage = err.optString("message");
                    }
                } catch (Exception ignored) {
                    // Keep HTTP status
                }
                return out;
            }

            JSONObject root = new JSONObject(raw.body);
            JSONArray candidates = root.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
                out.ok = false;
                out.status = 500;
                out.errorMessage = "Leere Antwort von Gemini erhalten.";
                return out;
            }

            JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
            JSONArray respParts = content != null ? content.optJSONArray("parts") : null;
            StringBuilder sb = new StringBuilder();
            if (respParts != null) {
                for (int i = 0; i < respParts.length(); i++) {
                    JSONObject p = respParts.optJSONObject(i);
                    if (p != null && !p.optBoolean("thought", false)) {
                        sb.append(p.optString("text", ""));
                    }
                }
            }

            String finalText = sb.toString().trim();
            if (finalText.isEmpty()) {
                out.ok = false;
                out.status = 500;
                out.errorMessage = "Leere Antwort von Gemini erhalten.";
                return out;
            }

            out.ok = true;
            out.text = finalText;
            return out;
        } catch (Exception e) {
            out.ok = false;
            out.status = 0;
            out.errorMessage = e.getMessage() != null ? e.getMessage() : "Netzwerkfehler";
            return out;
        }
    }

    private static String readStream(InputStream is) {
        if (is == null) return "";
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String stripJsonFences(String raw) {
        return raw
            .trim()
            .replaceAll("(?s)^```(?:json)?\\s*", "")
            .replaceAll("(?s)```\\s*$", "")
            .trim();
    }

    private static String buildSystemInstruction() {
        return "Du bist GewinnBuddy, ein präziser deutschsprachiger Instagram-Gewinnspiel-Analyst.\n" +
            "Du erhältst einen oder mehrere Screenshots des aktuellen Instagram-Bildschirms sowie das aktuelle Datum/Uhrzeit und den persönlichen Steckbrief des Nutzers.\n\n" +
            "DEINE AUFGABEN:\n" +
            "1. Prüfe zuerst, ob es sich wirklich um ein Gewinnspiel / Giveaway / Verlosung / Adventskalender-Türchen handelt.\n" +
            "2. Prüfe sorgfältig die Laufzeit anhand des heutigen Datums (Europe/Berlin):\n" +
            "   - Lies explizite Enddaten (z. B. \"bis 20.12.\", \"Teilnahmeschluss 18.12.2026 23:59\").\n" +
            "   - Achte auch auf sichtbare Beitrags-Altersangaben im Screenshot (z. B. \"vor 3 Wochen\", \"vor 2 Monaten\"). Wenn der Post \"bis Sonntag\" schreibt, aber \"vor 3 Wochen\" zeigt, ist er ABGELAUFEN (\"expired\")!\n" +
            "   - Wenn Ende < 24 Stunden -> \"ending_soon\". Wenn kein Datum sichtbar -> \"unknown\".\n" +
            "3. Extrahiere alle Teilnahmebedingungen als konkrete Aufgaben (follow, like, save, comment, story, dm_share, extra). Markiere Extralos-Bedingungen mit \"optional\": true.\n" +
            "4. Bestimme \"tagCount\" (wie viele Freunde markiert werden müssen, 0 wenn keine) sowie \"requiresDmShare\" und \"dmShareCount\".\n" +
            "5. FRAGEN, RÄTSEL, AKTIEN & KOMMENTAR-ANTWORTEN (SEHR WICHTIG!):\n" +
            "   - Erkenne, ob im Kommentar eine Frage beantwortet, ein Rätsel gelöst, eine Aktie/ein Unternehmen genannt oder eine Auswahl getroffen werden muss.\n" +
            "   - RÄTSEL & AKTIEN/UNTERNEHMEN (z. B. Trade Republic, Marken, Adventskalender):\n" +
            "     * Prüfe genau, ob ein bestimmtes Unternehmen, eine Aktie, Marke oder ein Rätsel gesucht wird (\"Welches Unternehmen suchen wir?\", \"Welche Aktie passt zum Text?\").\n" +
            "     * Gibt es aus den Hinweisen eine eindeutige richtige Lösung, löse sie korrekt und nenne genau dieses Unternehmen / diese Aktie in allen 3 Vorschlägen (leicht variiert).\n" +
            "     * Wird offen nach einer passenden Aktie/Firma zum Thema gefragt (z. B. Kaffee, KI, Weihnachten, Gaming), wähle 3 verschiedene bekannte, real börsennotierte Unternehmen/Aktien passend zum Text.\n" +
            "     * Verlangt der Post ein genaues Format (z. B. \"nur den Namen der Aktie\" oder \"ein Emoji\"), halte dich exakt daran.\n" +
            "   - PERSÖNLICHE FRAGEN & LEERER STECKBRIEF (Steckbrief ist komplett optional!):\n" +
            "     * Nutze den Steckbrief, wenn er ausgefüllt ist und passt.\n" +
            "     * Ist der Steckbrief leer oder enthält nichts zur Frage, DENKE DIR SELBST sofort 3 konkrete, abwechslungsreiche, natürliche deutsche Antworten aus (z. B. Pasta / Pizza / Tiramisu) — niemals Platzhalter wie [Aktie] oder [Essen]!\n" +
            "   - Schreibe in \"profileMatchNote\" kurz die Herleitung (z. B. \"Rätsel gelöst: NVIDIA\" oder \"Passend zum Post ausgedacht\").\n" +
            "   - WICHTIG: Schreibe in \"commentBodies\" KEINE @Accountnamen und KEINE @Platzhalter! Unsere App hängt die echten @Freunde selbst an.\n" +
            "   - Formuliere 3 abwechslungsreiche, lockere, echte deutsche Kommentare.\n\n" +
            "Gib AUSSCHLIESSLICH gültiges JSON zurück:\n" +
            "{\n" +
            "  \"isGiveaway\": boolean,\n" +
            "  \"notGiveawayReason\": string,\n" +
            "  \"organizerHandle\": string,\n" +
            "  \"coHostHandles\": string[],\n" +
            "  \"prize\": string,\n" +
            "  \"deadlineText\": string,\n" +
            "  \"deadlineIso\": string | null,\n" +
            "  \"postAgeHint\": string,\n" +
            "  \"status\": \"active\" | \"ending_soon\" | \"expired\" | \"unknown\",\n" +
            "  \"statusSummary\": string,\n" +
            "  \"tagCount\": number,\n" +
            "  \"requiresDmShare\": boolean,\n" +
            "  \"dmShareCount\": number,\n" +
            "  \"requiresStory\": boolean,\n" +
            "  \"storyIsOptional\": boolean,\n" +
            "  \"detectedQuestion\": string | null,\n" +
            "  \"profileMatchNote\": string | null,\n" +
            "  \"commentBodies\": string[],\n" +
            "  \"tasks\": [{ \"type\": \"follow\" | \"like\" | \"save\" | \"comment\" | \"story\" | \"dm_share\" | \"extra\", \"label\": string, \"detail\": string, \"optional\": boolean }]\n" +
            "}";
    }

    private static String buildUserPrompt(JSONObject profile) {
        TimeZone berlin = TimeZone.getTimeZone("Europe/Berlin");
        SimpleDateFormat deFmt = new SimpleDateFormat("EEEE, dd.MM.yyyy HH:mm", Locale.GERMANY);
        deFmt.setTimeZone(berlin);
        SimpleDateFormat isoFmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        isoFmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        Date now = new Date();

        String favFood = optOrFallback(profile, "favoriteFood");
        String travel = optOrFallback(profile, "travelDestinations");
        String hobbies = optOrFallback(profile, "hobbies");
        String style = optOrFallback(profile, "styleAndColors");
        String notes = optOrFallback(profile, "aboutMeNotes");
        String tone = profile != null ? profile.optString("tone", "casual") : "casual";
        String emoji = profile != null ? profile.optString("emojiLevel", "subtle") : "subtle";

        boolean hasAnyProfile =
            hasValue(profile, "favoriteFood") ||
            hasValue(profile, "travelDestinations") ||
            hasValue(profile, "hobbies") ||
            hasValue(profile, "styleAndColors") ||
            hasValue(profile, "aboutMeNotes");

        String toneText = "short".equals(tone)
            ? "kurz & knackig (1 kurzer Satz)"
            : "enthusiastic".equals(tone)
                ? "begeistert & herzlich"
                : "locker & freundlich (Alltags-Deutsch)";
        String emojiText = "none".equals(emoji)
            ? "keine Emojis"
            : "normal".equals(emoji)
                ? "2–3 passende Emojis"
                : "maximal 1 passendes Emoji am Ende";

        return "Aktuelles Datum & Uhrzeit (Europe/Berlin): " + deFmt.format(now) +
            " (ISO: " + isoFmt.format(now) + ")\n\n" +
            "PERSÖNLICHER STECKBRIEF DES NUTZERS" +
            (hasAnyProfile ? "" : " (leer — denke dir automatisch passende, natürliche und konkrete Antworten zum Post aus!)") +
            ":\n" +
            "- Lieblingsessen & Drinks: " + favFood + "\n" +
            "- Bevorzugte Reiseziele: " + travel + "\n" +
            "- Hobbys & Interessen: " + hobbies + "\n" +
            "- Stil & Lieblingsfarben: " + style + "\n" +
            "- Weitere Infos: " + notes + "\n" +
            "- Gewünschter Tonfall: " + toneText + "\n" +
            "- Emoji-Stil: " + emojiText + "\n\n" +
            "(Direkter Bildschirm-Scan aus Instagram — lies alle sichtbaren Infos, Post-Texte, Accountnamen und Zeitstempel direkt aus dem Bild.)";
    }

    private static boolean hasValue(JSONObject obj, String key) {
        return obj != null && !obj.optString(key, "").trim().isEmpty();
    }

    private static String optOrFallback(JSONObject obj, String key) {
        if (obj == null) return "(nicht ausgefüllt — bei Bedarf selbst was Passendes ausdenken)";
        String v = obj.optString(key, "").trim();
        return v.isEmpty() ? "(nicht ausgefüllt — bei Bedarf selbst was Passendes ausdenken)" : v;
    }

    private static OverlayLogic.OverlayAnalysis normalizeResponse(JSONObject raw, long nowMs) {
        OverlayLogic.OverlayAnalysis out = new OverlayLogic.OverlayAnalysis();
        out.isGiveaway = raw.optBoolean("isGiveaway", true);
        out.notGiveawayReason = raw.optString("notGiveawayReason", "").trim();
        out.organizerHandle = OverlayLogic.normalizeHandle(raw.optString("organizerHandle", ""));

        JSONArray coHosts = raw.optJSONArray("coHostHandles");
        if (coHosts != null) {
            for (int i = 0; i < coHosts.length(); i++) {
                String h = OverlayLogic.normalizeHandle(coHosts.optString(i, ""));
                if (!h.isEmpty() && !h.equalsIgnoreCase(out.organizerHandle)) {
                    out.coHostHandles.add(h);
                }
            }
        }

        String prize = raw.optString("prize", "").trim();
        out.prize = prize.isEmpty() ? "Gewinn laut Post" : prize;

        String dlText = raw.optString("deadlineText", "").trim();
        out.deadlineText = dlText.isEmpty() ? "Nicht eindeutig genannt" : dlText;

        String dlIsoRaw = raw.isNull("deadlineIso") ? null : raw.optString("deadlineIso", "").trim();
        Long parsedDeadlineMs = parseIsoDateMs(dlIsoRaw);
        out.deadlineIso = parsedDeadlineMs != null ? dlIsoRaw : null;

        out.postAgeHint = raw.optString("postAgeHint", "").trim();
        out.status = normalizeStatus(raw.optString("status", "unknown"), parsedDeadlineMs, nowMs);

        String summary = raw.optString("statusSummary", "").trim();
        if (summary.isEmpty()) {
            if ("expired".equals(out.status)) summary = "Teilnahmeschluss abgelaufen.";
            else if ("ending_soon".equals(out.status)) summary = "Endet innerhalb der nächsten 24 Stunden.";
            else if ("active".equals(out.status)) summary = "Gewinnspiel läuft noch.";
            else summary = "Laufzeit im Post prüfen.";
        }
        out.statusSummary = summary;

        out.tagCount = Math.max(0, Math.min(10, raw.optInt("tagCount", 0)));
        out.dmShareCount = Math.max(
            0,
            Math.min(5, raw.optInt("dmShareCount", raw.optBoolean("requiresDmShare", false) ? 1 : 0))
        );
        out.requiresDmShare = raw.optBoolean("requiresDmShare", false) || out.dmShareCount > 0;
        out.requiresStory = raw.optBoolean("requiresStory", false);
        out.storyIsOptional = raw.optBoolean("storyIsOptional", false);
        out.detectedQuestion = raw.isNull("detectedQuestion") ? null : emptyToNull(raw.optString("detectedQuestion", ""));
        out.profileMatchNote = raw.isNull("profileMatchNote") ? null : emptyToNull(raw.optString("profileMatchNote", ""));

        JSONArray rawComments = raw.optJSONArray("commentBodies");
        if (rawComments != null) {
            for (int i = 0; i < rawComments.length() && out.commentBodies.size() < 3; i++) {
                String clean = OverlayLogic.stripInjectedHandles(rawComments.optString(i, ""));
                if (!clean.isEmpty()) {
                    out.commentBodies.add(clean);
                }
            }
        }
        if (out.isGiveaway && out.commentBodies.isEmpty()) {
            out.commentBodies.add("Mega schönes Gewinnspiel, da mache ich super gerne mit!");
        }

        JSONArray rawTasks = raw.optJSONArray("tasks");
        if (rawTasks != null) {
            for (int i = 0; i < rawTasks.length(); i++) {
                JSONObject t = rawTasks.optJSONObject(i);
                if (t == null) continue;
                String label = t.optString("label", "").trim();
                if (label.isEmpty()) continue;
                OverlayLogic.TaskItem task = new OverlayLogic.TaskItem();
                task.id = "task_" + i;
                String candidateType = t.optString("type", "extra");
                task.type = VALID_TASK_TYPES.contains(candidateType) ? candidateType : "extra";
                task.label = label;
                task.detail = emptyToNull(t.optString("detail", ""));
                task.optional = t.optBoolean("optional", false);
                JSONArray rawTargets = t.optJSONArray("targetHandles");
                if (rawTargets != null) {
                    for (int k = 0; k < rawTargets.length(); k++) {
                        String normTarget = OverlayLogic.normalizeHandle(rawTargets.optString(k, ""));
                        if (!normTarget.isEmpty() && !task.targetHandles.contains(normTarget)) {
                            task.targetHandles.add(normTarget);
                        }
                    }
                }
                if ("follow".equals(task.type) && task.targetHandles.isEmpty()) {
                    if (!out.organizerHandle.isEmpty()) {
                        task.targetHandles.add(out.organizerHandle);
                    }
                    for (String ch : out.coHostHandles) {
                        if (!ch.isEmpty() && !task.targetHandles.contains(ch)) {
                            task.targetHandles.add(ch);
                        }
                    }
                }
                task.completed = false;
                out.tasks.add(task);
            }
        }

        try {
            JSONObject normalized = new JSONObject();
            normalized.put("isGiveaway", out.isGiveaway);
            normalized.put("notGiveawayReason", out.notGiveawayReason);
            normalized.put("organizerHandle", out.organizerHandle);
            normalized.put("coHostHandles", new JSONArray(out.coHostHandles));
            normalized.put("prize", out.prize);
            normalized.put("deadlineText", out.deadlineText);
            normalized.put("deadlineIso", out.deadlineIso != null ? out.deadlineIso : JSONObject.NULL);
            normalized.put("postAgeHint", out.postAgeHint);
            normalized.put("status", out.status);
            normalized.put("statusSummary", out.statusSummary);
            normalized.put("tagCount", out.tagCount);
            normalized.put("requiresDmShare", out.requiresDmShare);
            normalized.put("dmShareCount", out.dmShareCount);
            normalized.put("requiresStory", out.requiresStory);
            normalized.put("storyIsOptional", out.storyIsOptional);
            normalized.put("detectedQuestion", out.detectedQuestion != null ? out.detectedQuestion : JSONObject.NULL);
            normalized.put("profileMatchNote", out.profileMatchNote != null ? out.profileMatchNote : JSONObject.NULL);
            normalized.put("commentBodies", new JSONArray(out.commentBodies));
            normalized.put("sourceEngine", "gemini");

            JSONArray tasksJson = new JSONArray();
            for (OverlayLogic.TaskItem item : out.tasks) {
                JSONObject tj = new JSONObject();
                tj.put("id", item.id);
                tj.put("type", item.type);
                tj.put("label", item.label);
                if (item.detail != null) tj.put("detail", item.detail);
                tj.put("optional", item.optional);
                tj.put("completed", false);
                if (!item.targetHandles.isEmpty()) {
                    tj.put("targetHandles", new JSONArray(item.targetHandles));
                } else if ("follow".equals(item.type) && !out.organizerHandle.isEmpty()) {
                    JSONArray targets = new JSONArray();
                    targets.put(out.organizerHandle);
                    for (String ch : out.coHostHandles) targets.put(ch);
                    tj.put("targetHandles", targets);
                }
                tasksJson.put(tj);
            }
            normalized.put("tasks", tasksJson);
            out.rawNormalizedJson = normalized.toString();
        } catch (Exception ignored) {
            out.rawNormalizedJson = "";
        }

        return out;
    }

    private static String emptyToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String normalizeStatus(String rawStatus, Long deadlineMs, long nowMs) {
        if (deadlineMs != null) {
            long diff = deadlineMs - nowMs;
            if (diff < 0) return "expired";
            if (diff <= 24L * 60L * 60L * 1000L) return "ending_soon";
            if ("expired".equals(rawStatus)) return "expired";
            return "active";
        }
        if (
            "active".equals(rawStatus) ||
            "ending_soon".equals(rawStatus) ||
            "expired".equals(rawStatus) ||
            "unknown".equals(rawStatus)
        ) {
            return rawStatus;
        }
        return "unknown";
    }

    private static Long parseIsoDateMs(String iso) {
        if (iso == null || iso.isEmpty()) return null;
        String[] patterns = new String[] {
            "yyyy-MM-dd'T'HH:mm:ss.SSSX",
            "yyyy-MM-dd'T'HH:mm:ssX",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd"
        };
        for (String pattern : patterns) {
            try {
                SimpleDateFormat fmt = new SimpleDateFormat(pattern, Locale.US);
                fmt.setTimeZone(TimeZone.getTimeZone("Europe/Berlin"));
                Date d = fmt.parse(iso);
                if (d != null) return d.getTime();
            } catch (ParseException | IllegalArgumentException ignored) {
                // Try next pattern
            }
        }
        return null;
    }

    private static String mapError(int status, String rawMessage) {
        String detail = (rawMessage != null && !rawMessage.isEmpty()) ? (" [" + rawMessage + "]") : "";
        if (rawMessage != null && rawMessage.contains("FREE_TIER_VERIFICATION_REQUIRED")) {
            return "Google verlangt für dieses Free-Tier-Projekt eine kurze Verifizierung in AI Studio" + detail;
        }
        if (status == 400 && rawMessage != null && rawMessage.toLowerCase(Locale.ROOT).contains("api key")) {
            return "Gemini API-Key ungültig" + detail;
        }
        if (status == 401 || status == 403) {
            return "Zugriff von Google abgelehnt (HTTP " + status + ")" + detail;
        }
        if (status == 429) {
            return "Gemini-Minutenlimit erreicht — kurz warten & nochmal antippen" + detail;
        }
        if (status == 404) {
            return "Kein kompatibles Gemini-Modell für diesen Key gefunden (HTTP 404)" + detail;
        }
        return "Analyse fehlgeschlagen (HTTP " + status + ")" + detail;
    }
}
