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
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Direct REST client calling Google Gemini Vision from the Android OverlayAssistService.
 */
public final class GeminiOverlayClient {

    private static final Set<String> VALID_TASK_TYPES = new HashSet<>(
        Arrays.asList("follow", "like", "save", "comment", "story", "dm_share", "extra")
    );

    private GeminiOverlayClient() {}

    public static OverlayLogic.OverlayAnalysis analyzeScreenshots(
        String apiKey,
        String model,
        List<String> base64Jpegs,
        JSONObject profile
    ) throws Exception {
        String cleanKey = apiKey == null ? "" : apiKey.trim();
        if (cleanKey.isEmpty()) {
            throw new IllegalStateException("Kein Gemini API-Key hinterlegt. Bitte in GewinnBuddy unter Steckbrief eintragen.");
        }
        if (base64Jpegs == null || base64Jpegs.isEmpty()) {
            throw new IllegalStateException("Kein Bildschirminhalt aufgenommen.");
        }

        String primaryModel = (model == null || model.trim().isEmpty()) ? "gemini-2.5-flash" : model.trim();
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

        ApiResult res = callGemini(cleanKey, primaryModel, buildSystemInstruction(), parts);
        if (
            !res.ok &&
            !"gemini-2.5-flash-lite".equals(primaryModel) &&
            (res.status == 404 || res.status == 429 || res.status == 503)
        ) {
            res = callGemini(cleanKey, "gemini-2.5-flash-lite", buildSystemInstruction(), parts);
        }

        if (!res.ok || res.text == null || res.text.isEmpty()) {
            throw new IllegalStateException(mapError(res.status, res.errorMessage));
        }

        JSONObject rawJson = new JSONObject(stripJsonFences(res.text));
        return normalizeResponse(rawJson, System.currentTimeMillis());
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
        HttpURLConnection conn = null;
        try {
            String encodedModel = URLEncoder.encode(model, "UTF-8");
            URL url = new URL(
                "https://generativelanguage.googleapis.com/v1beta/models/" +
                encodedModel +
                ":generateContent"
            );
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(35_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", apiKey);

            JSONObject sysPart = new JSONObject();
            sysPart.put("text", systemInstruction);
            JSONObject sysObj = new JSONObject();
            sysObj.put("parts", new JSONArray().put(sysPart));

            JSONObject contentObj = new JSONObject();
            contentObj.put("role", "user");
            contentObj.put("parts", parts);

            JSONObject genConfig = new JSONObject();
            genConfig.put("temperature", 0.45);
            genConfig.put("maxOutputTokens", 1400);
            genConfig.put("responseMimeType", "application/json");

            JSONObject body = new JSONObject();
            body.put("systemInstruction", sysObj);
            body.put("contents", new JSONArray().put(contentObj));
            body.put("generationConfig", genConfig);

            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }

            int status = conn.getResponseCode();
            out.status = status;
            InputStream stream = status >= 200 && status < 300
                ? conn.getInputStream()
                : conn.getErrorStream();
            String respText = readStream(stream);

            if (status < 200 || status >= 300) {
                out.ok = false;
                out.errorMessage = "HTTP " + status;
                try {
                    JSONObject errJson = new JSONObject(respText);
                    JSONObject err = errJson.optJSONObject("error");
                    if (err != null && !err.optString("message", "").isEmpty()) {
                        out.errorMessage = err.optString("message");
                    }
                } catch (Exception ignored) {
                    // Keep HTTP status
                }
                return out;
            }

            JSONObject root = new JSONObject(respText);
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
                    if (p != null) {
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
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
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
            "5. FRAGEN & KOMMENTAR-ANTWORTEN:\n" +
            "   - Erkenne, ob im Kommentar eine Frage beantwortet oder Auswahl getroffen werden muss.\n" +
            "   - Beantworte sie authentisch & locker auf Deutsch mithilfe des Steckbriefs (oder anhand des Bildes, wenn der Steckbrief dazu nichts enthält).\n" +
            "   - WICHTIG: Schreibe in \"commentBodies\" KEINE @Accountnamen und KEINE @Platzhalter! Unsere App hängt die echten @Freunde selbst an.\n" +
            "   - Formuliere 3 abwechslungsreiche, natürliche deutsche Kommentare.\n\n" +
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
            "PERSÖNLICHER STECKBRIEF DES NUTZERS:\n" +
            "- Lieblingsessen & Drinks: " + favFood + "\n" +
            "- Bevorzugte Reiseziele: " + travel + "\n" +
            "- Hobbys & Interessen: " + hobbies + "\n" +
            "- Stil & Lieblingsfarben: " + style + "\n" +
            "- Weitere Infos: " + notes + "\n" +
            "- Gewünschter Tonfall: " + toneText + "\n" +
            "- Emoji-Stil: " + emojiText + "\n\n" +
            "(Direkter Bildschirm-Scan aus Instagram — lies alle sichtbaren Infos, Post-Texte, Accountnamen und Zeitstempel direkt aus dem Bild.)";
    }

    private static String optOrFallback(JSONObject obj, String key) {
        if (obj == null) return "(nicht ausgefüllt)";
        String v = obj.optString(key, "").trim();
        return v.isEmpty() ? "(nicht ausgefüllt)" : v;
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
                task.completed = false;
                out.tasks.add(task);
            }
        }

        // Build clean JSON matching TypeScript GiveawayAnalysis for "Open in App"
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
                if ("follow".equals(item.type) && !out.organizerHandle.isEmpty()) {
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
        if (status == 400 && rawMessage != null && rawMessage.toLowerCase(Locale.ROOT).contains("api key")) {
            return "Gemini API-Key ist ungültig.";
        }
        if (status == 401 || status == 403) {
            return "API-Key abgelehnt — bitte im Steckbrief prüfen.";
        }
        if (status == 429) {
            return "Gemini-Minutenlimit erreicht — kurz warten & nochmal antippen.";
        }
        if (status == 404) {
            return "Gemini-Modell nicht verfügbar.";
        }
        return "Analyse fehlgeschlagen: " + (rawMessage != null ? rawMessage : ("HTTP " + status));
    }
}
