package com.leonrgb.gewinnbuddy;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * SharedPreferences bridge keeping settings, Steckbrief, friends, history,
 * and overlay-captured events synchronized between React WebView and OverlayAssistService.
 */
public final class OverlaySyncStore {

    private static final String PREFS_NAME = "gewinnbuddy_overlay_sync";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_GEMINI_MODEL = "gemini_model";
    private static final String KEY_MAX_PER_HOUR = "max_per_hour";
    private static final String KEY_PROFILE_JSON = "profile_json";
    private static final String KEY_FRIENDS_JSON = "friends_json";
    private static final String KEY_HISTORY_JSON = "history_json";
    private static final String KEY_PENDING_PARTICIPATIONS = "pending_participations_json";
    private static final String KEY_PENDING_OPEN_IN_APP = "pending_open_in_app_json";
    private static final String KEY_AUTO_SUBMIT_ACTIONS = "auto_submit_actions";

    private static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite";
    private static final Set<String> DEPRECATED_MODELS = new HashSet<>(
        java.util.Arrays.asList(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.0-flash",
            "gemini-1.5-flash"
        )
    );

    private OverlaySyncStore() {}

    private static String normalizeModel(String rawModel) {
        String trimmed = rawModel == null ? "" : rawModel.trim();
        if (trimmed.isEmpty() || DEPRECATED_MODELS.contains(trimmed)) {
            return DEFAULT_GEMINI_MODEL;
        }
        return trimmed;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized void saveSyncState(
        Context ctx,
        String apiKey,
        String geminiModel,
        int maxPerHour,
        boolean autoSubmitActions,
        JSONObject profile,
        JSONArray friends,
        JSONArray history
    ) {
        int clampedMax = Math.max(1, Math.min(50, maxPerHour <= 0 ? 20 : maxPerHour));
        prefs(ctx)
            .edit()
            .putString(KEY_API_KEY, apiKey == null ? "" : apiKey.replaceAll("\\s+", ""))
            .putString(KEY_GEMINI_MODEL, normalizeModel(geminiModel))
            .putInt(KEY_MAX_PER_HOUR, clampedMax)
            .putBoolean(KEY_AUTO_SUBMIT_ACTIONS, autoSubmitActions)
            .putString(KEY_PROFILE_JSON, profile != null ? profile.toString() : "{}")
            .putString(KEY_FRIENDS_JSON, friends != null ? friends.toString() : "[]")
            .putString(KEY_HISTORY_JSON, history != null ? history.toString() : "[]")
            .apply();
    }

    public static String getApiKey(Context ctx) {
        return prefs(ctx).getString(KEY_API_KEY, "");
    }

    public static String getGeminiModel(Context ctx) {
        return normalizeModel(prefs(ctx).getString(KEY_GEMINI_MODEL, DEFAULT_GEMINI_MODEL));
    }

    public static int getMaxPerHour(Context ctx) {
        int max = prefs(ctx).getInt(KEY_MAX_PER_HOUR, 20);
        return Math.max(1, Math.min(50, max));
    }

    public static boolean getAutoSubmitActions(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_SUBMIT_ACTIONS, true);
    }

    public static JSONObject getProfileJson(Context ctx) {
        try {
            return new JSONObject(prefs(ctx).getString(KEY_PROFILE_JSON, "{}"));
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    public static synchronized List<OverlayLogic.FriendItem> loadFriends(Context ctx) {
        List<OverlayLogic.FriendItem> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY_FRIENDS_JSON, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                list.add(
                    new OverlayLogic.FriendItem(
                        obj.optString("id", ""),
                        obj.optString("handle", ""),
                        obj.optBoolean("canTag", true),
                        obj.optBoolean("canDm", true),
                        obj.optBoolean("active", true),
                        obj.optInt("tagCount", 0),
                        obj.isNull("lastTaggedAt") ? 0L : obj.optLong("lastTaggedAt", 0L),
                        obj.optInt("dmCount", 0),
                        obj.isNull("lastDmAt") ? 0L : obj.optLong("lastDmAt", 0L)
                    )
                );
            }
        } catch (Exception ignored) {
            // Return empty list on malformed JSON
        }
        return list;
    }

    public static synchronized List<OverlayLogic.HistoryItem> loadHistory(Context ctx) {
        List<OverlayLogic.HistoryItem> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY_HISTORY_JSON, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                list.add(
                    new OverlayLogic.HistoryItem(
                        obj.optString("id", ""),
                        obj.optLong("createdAt", 0L),
                        obj.optString("organizerHandle", ""),
                        obj.optString("prize", "")
                    )
                );
            }
        } catch (Exception ignored) {
            // Return empty list on malformed JSON
        }
        return list;
    }

    public static synchronized void recordParticipationFromOverlay(
        Context ctx,
        OverlayLogic.OverlayAnalysis analysis,
        String commentUsed,
        List<OverlayLogic.FriendItem> taggedFriends,
        List<OverlayLogic.FriendItem> dmFriends
    ) {
        long now = System.currentTimeMillis();
        String entryId = "part_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        JSONArray taggedHandlesJson = new JSONArray();
        JSONArray taggedIdsJson = new JSONArray();
        Set<String> taggedIdSet = new HashSet<>();
        if (taggedFriends != null) {
            for (OverlayLogic.FriendItem f : taggedFriends) {
                taggedHandlesJson.put(f.handle);
                taggedIdsJson.put(f.id);
                taggedIdSet.add(f.id);
            }
        }

        JSONArray dmHandlesJson = new JSONArray();
        JSONArray dmIdsJson = new JSONArray();
        Set<String> dmIdSet = new HashSet<>();
        if (dmFriends != null) {
            for (OverlayLogic.FriendItem f : dmFriends) {
                dmHandlesJson.put(f.handle);
                dmIdsJson.put(f.id);
                dmIdSet.add(f.id);
            }
        }

        JSONObject entryObj = new JSONObject();
        try {
            entryObj.put("id", entryId);
            entryObj.put("createdAt", now);
            entryObj.put(
                "organizerHandle",
                analysis.organizerHandle == null || analysis.organizerHandle.isEmpty()
                    ? "@unbekannt"
                    : analysis.organizerHandle
            );
            entryObj.put("prize", analysis.prize == null ? "Gewinn laut Post" : analysis.prize);
            if (analysis.deadlineIso != null && !analysis.deadlineIso.isEmpty()) {
                entryObj.put("deadlineIso", analysis.deadlineIso);
            } else {
                entryObj.put("deadlineIso", JSONObject.NULL);
            }
            entryObj.put("deadlineText", analysis.deadlineText == null ? "" : analysis.deadlineText);
            entryObj.put("commentUsed", commentUsed == null ? "" : commentUsed.trim());
            entryObj.put("taggedFriends", taggedHandlesJson);
            entryObj.put("dmFriends", dmHandlesJson);
            entryObj.put("outcome", "open");

            // 1. Update local friends snapshot immediately for subsequent overlay scans
            JSONArray friendsArr = new JSONArray(prefs(ctx).getString(KEY_FRIENDS_JSON, "[]"));
            for (int i = 0; i < friendsArr.length(); i++) {
                JSONObject f = friendsArr.optJSONObject(i);
                if (f == null) continue;
                String fid = f.optString("id", "");
                if (taggedIdSet.contains(fid)) {
                    f.put("tagCount", f.optInt("tagCount", 0) + 1);
                    f.put("lastTaggedAt", now);
                }
                if (dmIdSet.contains(fid)) {
                    f.put("dmCount", f.optInt("dmCount", 0) + 1);
                    f.put("lastDmAt", now);
                }
            }

            // 2. Prepend to local history snapshot
            JSONArray existingHistory = new JSONArray(prefs(ctx).getString(KEY_HISTORY_JSON, "[]"));
            JSONArray updatedHistory = new JSONArray();
            updatedHistory.put(entryObj);
            for (int i = 0; i < existingHistory.length(); i++) {
                updatedHistory.put(existingHistory.get(i));
            }

            // 3. Queue for React WebView sync
            JSONObject pendingPayload = new JSONObject();
            pendingPayload.put("entry", entryObj);
            pendingPayload.put("taggedFriendIds", taggedIdsJson);
            pendingPayload.put("dmFriendIds", dmIdsJson);

            JSONArray pendingArr = new JSONArray(
                prefs(ctx).getString(KEY_PENDING_PARTICIPATIONS, "[]")
            );
            pendingArr.put(pendingPayload);

            prefs(ctx)
                .edit()
                .putString(KEY_FRIENDS_JSON, friendsArr.toString())
                .putString(KEY_HISTORY_JSON, updatedHistory.toString())
                .putString(KEY_PENDING_PARTICIPATIONS, pendingArr.toString())
                .apply();
        } catch (Exception ignored) {
            // Keep existing state intact if serialization fails
        }
    }

    public static synchronized void savePendingOpenInApp(
        Context ctx,
        List<String> base64Images,
        OverlayLogic.OverlayAnalysis analysis
    ) {
        try {
            JSONObject payload = new JSONObject();
            JSONArray imgs = new JSONArray();
            if (base64Images != null) {
                for (String b64 : base64Images) {
                    if (b64 != null && !b64.isEmpty()) {
                        imgs.put(b64);
                    }
                }
            }
            payload.put("images", imgs);
            if (analysis != null && analysis.rawNormalizedJson != null && !analysis.rawNormalizedJson.isEmpty()) {
                payload.put("analysis", new JSONObject(analysis.rawNormalizedJson));
            } else {
                payload.put("analysis", JSONObject.NULL);
            }
            prefs(ctx).edit().putString(KEY_PENDING_OPEN_IN_APP, payload.toString()).apply();
        } catch (Exception ignored) {
            // Ignore malformed payload
        }
    }

    public static synchronized JSONArray drainPendingParticipations(Context ctx) {
        String raw = prefs(ctx).getString(KEY_PENDING_PARTICIPATIONS, "[]");
        prefs(ctx).edit().putString(KEY_PENDING_PARTICIPATIONS, "[]").apply();
        try {
            return new JSONArray(raw);
        } catch (Exception ignored) {
            return new JSONArray();
        }
    }

    public static synchronized JSONObject drainPendingOpenInApp(Context ctx) {
        String raw = prefs(ctx).getString(KEY_PENDING_OPEN_IN_APP, "");
        if (raw.isEmpty()) return null;
        prefs(ctx).edit().remove(KEY_PENDING_OPEN_IN_APP).apply();
        try {
            return new JSONObject(raw);
        } catch (Exception ignored) {
            return null;
        }
    }
}
