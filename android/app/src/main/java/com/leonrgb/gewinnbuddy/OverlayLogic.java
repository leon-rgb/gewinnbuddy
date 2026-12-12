package com.leonrgb.gewinnbuddy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java domain helpers for GewinnBuddy's floating overlay assistant.
 * Kept free of android.* and org.json.* dependencies so JVM unit tests run directly.
 */
public final class OverlayLogic {

    public static final long ONE_HOUR_MS = 3_600_000L;
    public static final long FORTY_EIGHT_HOURS_MS = 48L * ONE_HOUR_MS;
    public static final long TWENTY_ONE_DAYS_MS = 21L * 24L * ONE_HOUR_MS;

    private static final Pattern INSTAGRAM_URL_HANDLE_RE = Pattern.compile(
        "(?:https?://)?(?:www\\.)?instagram\\.com/([A-Za-z0-9._]{1,30})/?(?:\\?.*)?$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern HANDLE_RE = Pattern.compile("^[A-Za-z0-9._]{1,30}$");
    private static final Set<String> RESERVED_PATHS = new HashSet<>(
        Arrays.asList("p", "reel", "reels", "tv", "stories", "explore", "accounts")
    );

    private OverlayLogic() {}

    public static class FriendItem {
        public String id;
        public String handle;
        public boolean canTag;
        public boolean canDm;
        public boolean active;
        public int tagCount;
        public long lastTaggedAt;
        public int dmCount;
        public long lastDmAt;

        public FriendItem() {}

        public FriendItem(
            String id,
            String handle,
            boolean canTag,
            boolean canDm,
            boolean active,
            int tagCount,
            long lastTaggedAt,
            int dmCount,
            long lastDmAt
        ) {
            this.id = id;
            this.handle = handle;
            this.canTag = canTag;
            this.canDm = canDm;
            this.active = active;
            this.tagCount = tagCount;
            this.lastTaggedAt = lastTaggedAt;
            this.dmCount = dmCount;
            this.lastDmAt = lastDmAt;
        }
    }

    public static class HistoryItem {
        public String id;
        public long createdAt;
        public String organizerHandle;
        public String prize;

        public HistoryItem() {}

        public HistoryItem(String id, long createdAt, String organizerHandle, String prize) {
            this.id = id;
            this.createdAt = createdAt;
            this.organizerHandle = organizerHandle;
            this.prize = prize;
        }
    }

    public static class TaskItem {
        public String id;
        public String type;
        public String label;
        public String detail;
        public boolean optional;
        public List<String> targetHandles = new ArrayList<>();
        public boolean completed;
    }

    public static class OverlayAnalysis {
        public boolean isGiveaway;
        public String notGiveawayReason = "";
        public String organizerHandle = "";
        public List<String> coHostHandles = new ArrayList<>();
        public String prize = "";
        public String deadlineText = "";
        public String deadlineIso;
        public String postAgeHint = "";
        public String status = "unknown";
        public String statusSummary = "";
        public int tagCount;
        public boolean requiresDmShare;
        public int dmShareCount;
        public boolean requiresStory;
        public boolean storyIsOptional;
        public String detectedQuestion;
        public String profileMatchNote;
        public List<String> commentBodies = new ArrayList<>();
        public List<TaskItem> tasks = new ArrayList<>();
        public String rawNormalizedJson = "";
    }

    public static class HourlyStats {
        public final int countLastHour;
        public final int maxPerHour;
        public final int remaining;
        public final boolean isLimitReached;
        public final long nextSlotInMs;
        public final int nextSlotMinutes;

        public HourlyStats(
            int countLastHour,
            int maxPerHour,
            int remaining,
            boolean isLimitReached,
            long nextSlotInMs
        ) {
            this.countLastHour = countLastHour;
            this.maxPerHour = maxPerHour;
            this.remaining = remaining;
            this.isLimitReached = isLimitReached;
            this.nextSlotInMs = nextSlotInMs;
            this.nextSlotMinutes = nextSlotInMs <= 0
                ? 0
                : (int) Math.ceil((double) nextSlotInMs / 60_000.0);
        }
    }

    public static String normalizeHandle(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";

        Matcher m = INSTAGRAM_URL_HANDLE_RE.matcher(trimmed);
        String candidate = m.matches() ? m.group(1) : trimmed;
        if (candidate == null) return "";

        String cleaned = candidate
            .replaceAll("^@+", "")
            .replaceAll("[,;:!?)\\]]+$", "")
            .trim();

        if (cleaned.isEmpty() || !HANDLE_RE.matcher(cleaned).matches()) {
            return "";
        }
        if (RESERVED_PATHS.contains(cleaned.toLowerCase(Locale.ROOT))) {
            return "";
        }
        return "@" + cleaned;
    }

    public static String stripInjectedHandles(String body) {
        if (body == null) return "";
        return body
            .replaceAll("@[A-Za-z0-9._]+", "")
            .replace("{{TAGS}}", "")
            .replaceAll("\\s{2,}", " ")
            .trim();
    }

    public static List<FriendItem> pickRotatedFriends(
        List<FriendItem> friends,
        final boolean forDm,
        int count,
        List<String> excludeHandles,
        int offset
    ) {
        if (count <= 0 || friends == null || friends.isEmpty()) {
            return Collections.emptyList();
        }

        Set<String> excluded = new HashSet<>();
        if (excludeHandles != null) {
            for (String h : excludeHandles) {
                String norm = normalizeHandle(h).toLowerCase(Locale.ROOT);
                if (!norm.isEmpty()) {
                    excluded.add(norm);
                }
            }
        }

        List<FriendItem> eligible = new ArrayList<>();
        for (FriendItem f : friends) {
            if (f == null || !f.active) continue;
            if (forDm ? !f.canDm : !f.canTag) continue;
            String norm = normalizeHandle(f.handle).toLowerCase(Locale.ROOT);
            if (norm.isEmpty() || excluded.contains(norm)) continue;
            eligible.add(f);
        }

        if (eligible.isEmpty()) {
            return Collections.emptyList();
        }

        Collections.sort(
            eligible,
            new Comparator<FriendItem>() {
                @Override
                public int compare(FriendItem a, FriendItem b) {
                    long aLast = forDm ? a.lastDmAt : a.lastTaggedAt;
                    long bLast = forDm ? b.lastDmAt : b.lastTaggedAt;
                    if (aLast != bLast) {
                        return Long.compare(aLast, bLast);
                    }
                    int aCount = forDm ? a.dmCount : a.tagCount;
                    int bCount = forDm ? b.dmCount : b.tagCount;
                    if (aCount != bCount) {
                        return Integer.compare(aCount, bCount);
                    }
                    String ah = a.handle == null ? "" : a.handle;
                    String bh = b.handle == null ? "" : b.handle;
                    return ah.compareToIgnoreCase(bh);
                }
            }
        );

        int size = eligible.size();
        int normOffset = ((offset % size) + size) % size;
        List<FriendItem> rotated = new ArrayList<>(size);
        rotated.addAll(eligible.subList(normOffset, size));
        rotated.addAll(eligible.subList(0, normOffset));

        return rotated.subList(0, Math.min(count, size));
    }

    public static String composeComment(String body, List<String> taggedHandles) {
        String cleanBody = body == null ? "" : body.trim();
        List<String> cleanTags = new ArrayList<>();
        if (taggedHandles != null) {
            for (String h : taggedHandles) {
                String norm = normalizeHandle(h);
                if (!norm.isEmpty()) {
                    cleanTags.add(norm);
                }
            }
        }

        if (cleanTags.isEmpty()) {
            return cleanBody.replace("{{TAGS}}", "").replaceAll("\\s{2,}", " ").trim();
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cleanTags.size(); i++) {
            if (i > 0) sb.append(' ');
            sb.append(cleanTags.get(i));
        }
        String tagString = sb.toString();

        if (cleanBody.contains("{{TAGS}}")) {
            return cleanBody.replace("{{TAGS}}", tagString).replaceAll("\\s{2,}", " ").trim();
        }
        if (cleanBody.isEmpty()) {
            return tagString;
        }
        return cleanBody + " " + tagString;
    }

    public static HourlyStats computeHourlyStats(
        List<HistoryItem> entries,
        int maxPerHour,
        long nowMs
    ) {
        int safeMax = Math.max(1, Math.min(50, maxPerHour <= 0 ? 20 : maxPerHour));
        long cutoff = nowMs - ONE_HOUR_MS;
        List<Long> timestamps = new ArrayList<>();

        if (entries != null) {
            for (HistoryItem entry : entries) {
                if (entry == null) continue;
                if (entry.createdAt > cutoff && entry.createdAt <= nowMs + 60_000L) {
                    timestamps.add(entry.createdAt);
                }
            }
        }
        Collections.sort(timestamps);

        int countLastHour = timestamps.size();
        int remaining = Math.max(0, safeMax - countLastHour);
        boolean isLimitReached = countLastHour >= safeMax;

        long nextSlotInMs = 0L;
        if (!timestamps.isEmpty() && isLimitReached) {
            long oldestRelevant = timestamps.get(timestamps.size() - safeMax);
            nextSlotInMs = Math.max(0L, oldestRelevant + ONE_HOUR_MS - nowMs);
        }

        return new HourlyStats(countLastHour, safeMax, remaining, isLimitReached, nextSlotInMs);
    }

    public static HistoryItem findDuplicate(
        List<HistoryItem> entries,
        String organizerHandle,
        String prize,
        long nowMs
    ) {
        if (entries == null || entries.isEmpty()) return null;
        String candOrg = normalizeHandle(organizerHandle).toLowerCase(Locale.ROOT);
        if (candOrg.isEmpty()) return null;

        for (HistoryItem entry : entries) {
            if (entry == null) continue;
            String entryOrg = normalizeHandle(entry.organizerHandle).toLowerCase(Locale.ROOT);
            if (!entryOrg.equals(candOrg)) continue;

            long ageMs = Math.max(0L, nowMs - entry.createdAt);
            if (ageMs > TWENTY_ONE_DAYS_MS) continue;

            if (prize != null && !prize.trim().isEmpty() && entry.prize != null && !entry.prize.trim().isEmpty()) {
                double overlap = computeTokenOverlap(prize, entry.prize);
                if (overlap >= 0.5) return entry;
            }
            if (ageMs <= FORTY_EIGHT_HOURS_MS) {
                return entry;
            }
        }
        return null;
    }

    private static Set<String> tokenizePrize(String prize) {
        Set<String> tokens = new HashSet<>();
        if (prize == null) return tokens;
        String cleaned = prize
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{N}\\s]", " ");
        for (String w : cleaned.split("\\s+")) {
            if (w.length() >= 3) {
                tokens.add(w);
            }
        }
        return tokens;
    }

    private static double computeTokenOverlap(String a, String b) {
        Set<String> tokensA = tokenizePrize(a);
        Set<String> tokensB = tokenizePrize(b);
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0.0;
        int overlap = 0;
        for (String t : tokensA) {
            if (tokensB.contains(t)) overlap++;
        }
        return (double) overlap / (double) Math.min(tokensA.size(), tokensB.size());
    }
}
