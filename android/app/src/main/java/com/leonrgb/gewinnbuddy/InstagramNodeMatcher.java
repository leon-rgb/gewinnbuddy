package com.leonrgb.gewinnbuddy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java matcher for Instagram Accessibility node trees across German & English UIs.
 * Contains zero android.* imports so all matching heuristics run directly under JVM JUnit tests.
 */
public final class InstagramNodeMatcher {

    private static final Pattern MENTION_PATTERN = Pattern.compile("@([A-Za-z0-9._]{1,30})");
    private static final Pattern LIKE_COUNT_TEXT_RE = Pattern.compile(
        "(?:^\\d[\\d.,\\s]*(?:likes?|gefällt)|gefällt\\s+.*\\b(?:mal|personen|weiteren)\\b|\\blikes?\\s+ansehen\\b|\\bview\\s+likes\\b)",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern WORD_LIKED_RE = Pattern.compile("\\bliked\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIEW_ALL_COMMENTS_RE = Pattern.compile(
        "^(?:alle\\s+.*kommentare|view\\s+all\\s+.*comments)",
        Pattern.CASE_INSENSITIVE
    );

    private InstagramNodeMatcher() {}

    public static class NodeSnapshot {
        public final int index;
        public final String viewId;
        public final String className;
        public final String text;
        public final String contentDescription;
        public final String hintText;
        public final boolean clickable;
        public final boolean enabled;
        public final boolean selected;
        public final boolean editable;
        public final boolean visible;
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;

        public NodeSnapshot(
            int index,
            String viewId,
            String className,
            String text,
            String contentDescription,
            String hintText,
            boolean clickable,
            boolean enabled,
            boolean selected,
            boolean editable,
            boolean visible,
            int left,
            int top,
            int right,
            int bottom
        ) {
            this.index = index;
            this.viewId = safe(viewId);
            this.className = safe(className);
            this.text = safe(text);
            this.contentDescription = safe(contentDescription);
            this.hintText = safe(hintText);
            this.clickable = clickable;
            this.enabled = enabled;
            this.selected = selected;
            this.editable = editable;
            this.visible = visible;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public int width() {
            return Math.max(0, right - left);
        }

        public int height() {
            return Math.max(0, bottom - top);
        }

        public int centerX() {
            return (left + right) / 2;
        }

        public int centerY() {
            return (top + bottom) / 2;
        }

        public boolean isOnScreen(int screenW, int screenH) {
            if (!visible) return false;
            if (width() <= 0 || height() <= 0) return false;
            int cx = centerX();
            int cy = centerY();
            return cx >= 0 && cx <= screenW && cy >= 0 && cy <= screenH;
        }
    }

    public enum MatchStatus {
        FOUND,
        ALREADY_DONE,
        NOT_FOUND
    }

    public static class MatchResult {
        public final MatchStatus status;
        public final int nodeIndex;
        public final String reason;

        private MatchResult(MatchStatus status, int nodeIndex, String reason) {
            this.status = status;
            this.nodeIndex = nodeIndex;
            this.reason = reason;
        }

        public static MatchResult found(int nodeIndex) {
            return new MatchResult(MatchStatus.FOUND, nodeIndex, "");
        }

        public static MatchResult alreadyDone(String reason) {
            return new MatchResult(MatchStatus.ALREADY_DONE, -1, safe(reason));
        }

        public static MatchResult notFound(String reason) {
            return new MatchResult(MatchStatus.NOT_FOUND, -1, safe(reason));
        }
    }

    public static MatchResult findLikeButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Kein Like-Button gefunden.");
        }

        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;

            String id = idTail(n.viewId);
            if (
                id.contains("comment") ||
                id.contains("story_viewer") ||
                id.contains("like_count") ||
                id.contains("textview_likes") ||
                id.contains("likes_count")
            ) {
                continue;
            }

            String desc = norm(n.contentDescription);
            String txt = norm(n.text);
            if (isLikeCountLabel(desc) || isLikeCountLabel(txt)) {
                continue;
            }

            boolean alreadyState = isAlreadyLikedNode(n, desc, txt);
            int score = 0;

            if (
                id.equals("row_feed_button_like") ||
                id.equals("like_button") ||
                id.equals("ufi_like_button")
            ) {
                score = 120;
            } else if (id.contains("like_button") && !id.contains("comment")) {
                score = 95;
            } else if (desc.equals("gefällt mir") || desc.equals("like")) {
                score = 90;
            } else if (
                desc.startsWith("gefällt mir,") ||
                desc.startsWith("like,") ||
                desc.startsWith("gefällt mir-angabe")
            ) {
                score = 75;
            } else if (alreadyState && (id.contains("like") || desc.contains("gefällt") || desc.contains("like"))) {
                score = 85;
            }

            if (score > 0 && (n.clickable || n.enabled)) {
                score += 5;
            }

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        if (bestNode == null) {
            return MatchResult.notFound("Like-Button auf dem aktuellen Bildschirm nicht gefunden.");
        }
        if (isAlreadyLikedNode(bestNode, norm(bestNode.contentDescription), norm(bestNode.text))) {
            return MatchResult.alreadyDone("Beitrag war bereits gelikt ♥");
        }
        return MatchResult.found(bestNode.index);
    }

    public static MatchResult findSaveButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Speichern-Button nicht gefunden.");
        }

        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;

            String id = idTail(n.viewId);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);
            boolean already = isAlreadySavedNode(n, desc, txt);

            int score = 0;
            if (
                id.equals("row_feed_button_save") ||
                id.equals("save_button") ||
                id.equals("ufi_save_button")
            ) {
                score = 120;
            } else if (id.contains("save_button")) {
                score = 95;
            } else if (
                equalsAny(desc, "speichern", "save", "add to saved", "zu gespeichert hinzufügen", "zu „gespeichert“ hinzufügen", "beitrag speichern", "reel speichern") ||
                equalsAny(txt, "speichern", "save", "add to saved", "zu gespeichert hinzufügen", "zu „gespeichert“ hinzufügen", "beitrag speichern", "reel speichern")
            ) {
                score = 90;
            } else if (already) {
                score = 85;
            }

            if (score > 0 && n.clickable) {
                score += 5;
            }

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        if (bestNode == null) {
            return MatchResult.notFound("Speichern-Button auf dem aktuellen Bildschirm nicht gefunden.");
        }
        if (isAlreadySavedNode(bestNode, norm(bestNode.contentDescription), norm(bestNode.text))) {
            return MatchResult.alreadyDone("Beitrag war bereits gespeichert ✓");
        }
        return MatchResult.found(bestNode.index);
    }

    public static MatchResult findMoreOptionsButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Optionen-Button nicht gefunden.");
        }

        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;

            String id = idTail(n.viewId);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);

            int score = 0;
            if (
                id.equals("clips_ufi_more_button") ||
                id.equals("more_button") ||
                id.equals("button_more")
            ) {
                score = 120;
            } else if (
                equalsAny(desc, "mehr", "more", "weitere optionen", "more options", "weitere beitragsoptionen") ||
                equalsAny(txt, "weitere optionen", "more options", "weitere beitragsoptionen")
            ) {
                score = 90;
            }

            if (score > 0 && n.clickable) {
                score += 5;
            }

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Kein Mehr-Optionen-Button gefunden.");
    }

    public static MatchResult findInlineFollowButton(
        List<NodeSnapshot> nodes,
        String expectedHandle,
        int screenW,
        int screenH
    ) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Kein Inline-Folgen-Button gefunden.");
        }

        String bareExpected = stripAt(expectedHandle).toLowerCase(Locale.ROOT);
        boolean handleVisibleOnScreen = bareExpected.isEmpty() || containsTextIgnoreCase(nodes, bareExpected);
        int suggestionCutoffY = findSuggestionsCutoffY(nodes, screenW, screenH);

        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;
            if (suggestionCutoffY >= 0 && n.top >= suggestionCutoffY) continue;

            String id = idTail(n.viewId);
            boolean explicitInlineId =
                id.equals("clips_author_follow_button") ||
                id.equals("inline_follow_button") ||
                id.equals("row_feed_follow_button");

            if (!handleVisibleOnScreen && !explicitInlineId) {
                continue;
            }

            String desc = norm(n.contentDescription);
            String txt = norm(n.text);
            boolean already = isFollowingStateText(txt) || isFollowingStateText(desc);
            boolean followCta = isFollowCtaText(txt) || isFollowCtaText(desc);

            if (!already && !followCta) continue;

            int score = explicitInlineId ? 120 : 85;
            if (n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        if (bestNode == null) {
            return MatchResult.notFound("Kein passender Folgen-Button im Feed gefunden.");
        }
        String desc = norm(bestNode.contentDescription);
        String txt = norm(bestNode.text);
        if (isFollowingStateText(txt) || isFollowingStateText(desc)) {
            return MatchResult.alreadyDone("Du folgst diesem Account bereits ✓");
        }
        return MatchResult.found(bestNode.index);
    }

    public static MatchResult findProfileFollowButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Profil-Folgen-Button nicht gefunden.");
        }

        int upperLimitY = (int) Math.round(screenH * 0.62);
        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;
            if (n.top >= upperLimitY) continue;

            String id = idTail(n.viewId);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);
            boolean already = isFollowingStateText(txt) || isFollowingStateText(desc);
            boolean followCta = isFollowCtaText(txt) || isFollowCtaText(desc);

            if (!already && !followCta && !id.equals("profile_header_follow_button") && !id.equals("follow_button")) {
                continue;
            }

            int score = 0;
            if (id.equals("profile_header_follow_button")) {
                score = 130;
            } else if (id.equals("follow_button")) {
                score = 110;
            } else if (followCta || already) {
                score = 90;
            }

            if (score > 0 && n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        if (bestNode == null) {
            return MatchResult.notFound("Folgen-Button im Profil-Header nicht gefunden.");
        }
        String desc = norm(bestNode.contentDescription);
        String txt = norm(bestNode.text);
        if (isFollowingStateText(txt) || isFollowingStateText(desc)) {
            return MatchResult.alreadyDone("Du folgst diesem Account bereits ✓");
        }
        return MatchResult.found(bestNode.index);
    }

    public static MatchResult findCommentButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Kommentar-Button nicht gefunden.");
        }

        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;

            String id = idTail(n.viewId);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);

            int score = 0;
            if (
                id.equals("row_feed_button_comment") ||
                id.equals("comment_button") ||
                id.equals("ufi_comment_button")
            ) {
                score = 120;
            } else if (
                equalsAny(desc, "kommentieren", "comment", "kommentar", "kommentare", "comments", "kommentar hinzufügen", "add a comment")
            ) {
                score = 95;
            } else if (VIEW_ALL_COMMENTS_RE.matcher(txt).find() || VIEW_ALL_COMMENTS_RE.matcher(desc).find()) {
                score = 60;
            }

            if (score > 0 && n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Kommentar-Button nicht gefunden.");
    }

    public static MatchResult findCommentInput(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Kommentarfeld nicht gefunden.");
        }

        int bottomCutoffY = (int) Math.round(screenH * 0.60);
        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;

            boolean isEdit = n.editable || n.className.toLowerCase(Locale.ROOT).contains("edittext");
            if (!isEdit) continue;

            String id = idTail(n.viewId);
            String hint = norm(n.hintText);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);
            if (
                id.contains("search") ||
                hint.contains("suchen") ||
                hint.contains("search") ||
                desc.contains("suchen") ||
                desc.contains("search")
            ) {
                continue;
            }

            int score = 0;
            if (
                id.equals("layout_comment_thread_edittext") ||
                id.equals("comment_composer_edittext") ||
                id.equals("composer_edittext")
            ) {
                score = 130;
            } else if (
                hint.contains("kommentar") ||
                hint.contains("comment") ||
                desc.contains("kommentar") ||
                desc.contains("comment") ||
                txt.contains("kommentar") ||
                txt.contains("comment")
            ) {
                score = 100;
            } else if (n.top >= bottomCutoffY) {
                score = 70;
            }

            if (score > 0 && n.enabled) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Kommentar-Eingabefeld nicht gefunden.");
    }

    public static MatchResult findCommentPostButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Posten-Button nicht gefunden.");
        }

        int midCutoffY = (int) Math.round(screenH * 0.40);
        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH) || !n.enabled) continue;

            String id = idTail(n.viewId);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);

            int score = 0;
            if (id.equals("layout_comment_thread_post_button") || id.equals("comment_post_button")) {
                score = 130;
            } else if (
                equalsAny(txt, "posten", "post", "kommentar posten", "post comment", "veröffentlichen") ||
                equalsAny(desc, "posten", "post", "kommentar posten", "post comment", "veröffentlichen")
            ) {
                score = 105;
            } else if (
                n.top > midCutoffY &&
                (equalsAny(txt, "senden", "send") || equalsAny(desc, "senden", "send"))
            ) {
                score = 80;
            }

            if (score > 0 && n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Kein aktiver Posten-Button gefunden.");
    }

    public static MatchResult findShareButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Teilen-Button nicht gefunden.");
        }

        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;

            String id = idTail(n.viewId);
            if (id.contains("story_share_button")) continue;

            String desc = norm(n.contentDescription);
            int score = 0;

            if (
                id.equals("row_feed_button_share") ||
                id.equals("share_button") ||
                id.equals("ufi_share_button") ||
                id.equals("direct_share_button") ||
                id.equals("clips_ufi_share_button")
            ) {
                score = 120;
            } else if (
                equalsAny(
                    desc,
                    "teilen",
                    "senden",
                    "share",
                    "send",
                    "beitrag senden",
                    "beitrag teilen",
                    "send post",
                    "share post",
                    "reel teilen",
                    "share reel"
                )
            ) {
                score = 95;
            }

            if (score > 0 && n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Teilen-/Senden-Button nicht gefunden.");
    }

    public static MatchResult findAddToStoryButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("„Zur Story hinzufügen“ nicht gefunden.");
        }

        int minTop = (int) Math.round(screenH * 0.35);
        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;

            String desc = norm(n.contentDescription);
            String txt = norm(n.text);

            int score = 0;
            if (
                containsAny(
                    txt,
                    "zu story hinzufügen",
                    "zur story hinzufügen",
                    "in story teilen",
                    "in deiner story teilen",
                    "zur deiner story",
                    "story hinzufügen",
                    "in meiner story",
                    "add to story",
                    "add post to your story",
                    "add reel to your story",
                    "add to your story",
                    "share to story"
                ) ||
                containsAny(
                    desc,
                    "zu story hinzufügen",
                    "zur story hinzufügen",
                    "in story teilen",
                    "in deiner story teilen",
                    "zur deiner story",
                    "story hinzufügen",
                    "in meiner story",
                    "add to story",
                    "add post to your story",
                    "add reel to your story",
                    "add to your story",
                    "share to story"
                )
            ) {
                score = 110;
            } else if (
                n.top > minTop &&
                (equalsAny(txt, "zu story", "zur story", "story") || equalsAny(desc, "zu story", "zur story", "story"))
            ) {
                score = 85;
            }

            if (score > 0 && n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Option „Zur Story hinzufügen“ nicht gefunden.");
    }

    public static MatchResult findPublishStoryButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Story-Veröffentlichen-Button nicht gefunden.");
        }

        int minTop = (int) Math.round(screenH * 0.65);
        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;
            if (n.top <= minTop) continue;

            String id = idTail(n.viewId);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);

            if (
                txt.contains("enge freunde") ||
                txt.contains("close friends") ||
                desc.contains("enge freunde") ||
                desc.contains("close friends")
            ) {
                continue;
            }

            int score = 0;
            if (id.equals("story_share_button") || id.equals("share_story_button")) {
                score = 130;
            } else if (
                containsAny(txt, "deine story", "your story", "in deiner story teilen", "share to your story", "story teilen") ||
                containsAny(desc, "deine story", "your story", "in deiner story teilen", "share to your story", "story teilen")
            ) {
                score = 100;
            }

            if (score > 0 && n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("„Deine Story“-Button im Editor nicht gefunden.");
    }

    public static MatchResult findStoryConfirmShareButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Story-Bestätigungsbutton nicht gefunden.");
        }

        boolean storyDialogVisible =
            containsTextIgnoreCase(nodes, "deine story") || containsTextIgnoreCase(nodes, "your story");
        if (!storyDialogVisible) {
            return MatchResult.notFound("Kein Story-Bestätigungsdialog sichtbar.");
        }

        int minTop = (int) Math.round(screenH * 0.55);
        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH) || !n.enabled) continue;
            if (n.top <= minTop) continue;

            String desc = norm(n.contentDescription);
            String txt = norm(n.text);
            if (
                txt.contains("enge freunde") ||
                txt.contains("close friends") ||
                desc.contains("enge freunde") ||
                desc.contains("close friends")
            ) {
                continue;
            }

            if (equalsAny(txt, "teilen", "share") || equalsAny(desc, "teilen", "share")) {
                int score = n.clickable ? 105 : 95;
                if (score > bestScore) {
                    bestScore = score;
                    bestNode = n;
                }
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Kein „Teilen“-Button im Story-Dialog gefunden.");
    }

    public static MatchResult findShareSheetSearchInput(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Suchfeld im Teilen-Menü nicht gefunden.");
        }

        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;

            String id = idTail(n.viewId);
            String hint = norm(n.hintText);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);
            boolean isEdit = n.editable || n.className.toLowerCase(Locale.ROOT).contains("edittext");

            int score = 0;
            if (
                id.equals("search_edit_text") ||
                id.equals("direct_share_sheet_search_bar") ||
                id.equals("row_search_edit_text") ||
                id.equals("search_bar")
            ) {
                score = 125;
            } else if (
                isEdit &&
                (hint.contains("suchen") ||
                    hint.contains("search") ||
                    desc.contains("suchen") ||
                    desc.contains("search") ||
                    txt.contains("suchen") ||
                    txt.contains("search"))
            ) {
                score = 95;
            }

            if (score > 0 && n.enabled) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Suchfeld im Teilen-Menü nicht gefunden.");
    }

    public static MatchResult findDmRecipientMatch(
        List<NodeSnapshot> nodes,
        String bareHandle,
        int screenW,
        int screenH
    ) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("Empfänger nicht gefunden.");
        }

        String lowerBare = stripAt(bareHandle).toLowerCase(Locale.ROOT);
        if (lowerBare.isEmpty()) {
            return MatchResult.notFound("Kein gültiger Empfänger-Handle.");
        }

        int minTop = (int) Math.round(screenH * 0.15);
        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;
            if (n.top <= minTop) continue;
            if (n.editable || n.className.toLowerCase(Locale.ROOT).contains("edittext")) continue;
            if (idTail(n.viewId).contains("search")) continue;

            String txt = norm(n.text);
            String desc = norm(n.contentDescription);
            boolean exactMatch =
                txt.equals(lowerBare) ||
                txt.equals("@" + lowerBare) ||
                desc.equals(lowerBare) ||
                desc.equals("@" + lowerBare);
            boolean partialMatch = txt.contains(lowerBare) || desc.contains(lowerBare);

            if (!exactMatch && !partialMatch) continue;

            int score = exactMatch ? 120 : 85;
            if (n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Freund „@" + lowerBare + "“ nicht in den Suchergebnissen gefunden.");
    }

    public static MatchResult findDmSendButton(List<NodeSnapshot> nodes, int screenW, int screenH) {
        if (nodes == null || nodes.isEmpty()) {
            return MatchResult.notFound("DM-Senden-Button nicht gefunden.");
        }

        int minTop = (int) Math.round(screenH * 0.45);
        NodeSnapshot bestNode = null;
        int bestScore = 0;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH) || !n.enabled) continue;
            if (n.top <= minTop) continue;

            String id = idTail(n.viewId);
            String desc = norm(n.contentDescription);
            String txt = norm(n.text);

            if (txt.contains("gesendet") || txt.contains("sent") || desc.contains("gesendet") || desc.contains("sent")) {
                continue;
            }

            int score = 0;
            if (id.equals("direct_send_button") || id.equals("send_button")) {
                score = 125;
            } else if (
                equalsAny(txt, "senden", "send", "separat senden", "send separately") ||
                equalsAny(desc, "senden", "send", "separat senden", "send separately")
            ) {
                score = 100;
            }

            if (score > 0 && n.clickable) score += 5;

            if (score > bestScore) {
                bestScore = score;
                bestNode = n;
            }
        }

        return bestNode != null
            ? MatchResult.found(bestNode.index)
            : MatchResult.notFound("Senden-Button für DM nicht gefunden.");
    }

    public static List<String> extractTargetHandlesForFollow(
        OverlayLogic.TaskItem task,
        OverlayLogic.OverlayAnalysis analysis
    ) {
        List<String> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        if (task != null) {
            if (task.targetHandles != null) {
                for (String raw : task.targetHandles) {
                    addUniqueHandle(result, seen, raw);
                }
            }
            extractMentions(task.label, result, seen);
            extractMentions(task.detail, result, seen);
        }

        if (result.isEmpty() && analysis != null) {
            addUniqueHandle(result, seen, analysis.organizerHandle);
            if (analysis.coHostHandles != null) {
                for (String co : analysis.coHostHandles) {
                    addUniqueHandle(result, seen, co);
                }
            }
        }

        if (result.size() > 5) {
            return new ArrayList<>(result.subList(0, 5));
        }
        return result;
    }

    private static void extractMentions(String text, List<String> out, Set<String> seen) {
        if (text == null || text.isEmpty()) return;
        Matcher m = MENTION_PATTERN.matcher(text);
        while (m.find()) {
            addUniqueHandle(out, seen, "@" + m.group(1));
        }
    }

    private static void addUniqueHandle(List<String> out, Set<String> seen, String raw) {
        String normHandle = OverlayLogic.normalizeHandle(raw);
        if (normHandle.isEmpty()) return;
        String key = normHandle.toLowerCase(Locale.ROOT);
        if (!seen.contains(key)) {
            seen.add(key);
            out.add(normHandle);
        }
    }

    private static boolean isAlreadyLikedNode(NodeSnapshot n, String desc, String txt) {
        if (n.selected) return true;
        String combined = desc + " " + txt;
        if (
            combined.contains("unlike") ||
            combined.contains("gefällt mir nicht mehr") ||
            combined.contains("gefällt-mir-angabe entfernen") ||
            combined.contains("remove like")
        ) {
            return true;
        }
        return WORD_LIKED_RE.matcher(desc).find() || WORD_LIKED_RE.matcher(txt).find();
    }

    private static boolean isLikeCountLabel(String s) {
        if (s == null || s.isEmpty()) return false;
        return LIKE_COUNT_TEXT_RE.matcher(s).find();
    }

    private static boolean isAlreadySavedNode(NodeSnapshot n, String desc, String txt) {
        if (n.selected) return true;
        if (
            containsAny(
                desc,
                "remove from saved",
                "aus gespeichert entfernen",
                "aus „gespeichert“ entfernen",
                "unsave",
                "nicht mehr speichern"
            ) ||
            containsAny(
                txt,
                "remove from saved",
                "aus gespeichert entfernen",
                "aus „gespeichert“ entfernen",
                "unsave",
                "nicht mehr speichern"
            )
        ) {
            return true;
        }
        return equalsAny(desc, "saved", "gespeichert") || equalsAny(txt, "saved", "gespeichert");
    }

    private static boolean isFollowingStateText(String s) {
        return equalsAny(s, "gefolgt", "abonniert", "following", "angefragt", "requested");
    }

    private static boolean isFollowCtaText(String s) {
        return equalsAny(s, "folgen", "follow", "auch folgen", "follow back");
    }

    private static int findSuggestionsCutoffY(List<NodeSnapshot> nodes, int screenW, int screenH) {
        int minTop = Integer.MAX_VALUE;
        for (NodeSnapshot n : nodes) {
            if (n == null || !n.isOnScreen(screenW, screenH)) continue;
            String txt = norm(n.text);
            String desc = norm(n.contentDescription);
            if (
                txt.contains("vorschläge für dich") ||
                txt.contains("suggested for you") ||
                desc.contains("vorschläge für dich") ||
                desc.contains("suggested for you")
            ) {
                if (n.top < minTop) {
                    minTop = n.top;
                }
            }
        }
        return minTop == Integer.MAX_VALUE ? -1 : minTop;
    }

    private static boolean containsTextIgnoreCase(List<NodeSnapshot> nodes, String needleLower) {
        for (NodeSnapshot n : nodes) {
            if (n == null || !n.visible) continue;
            if (norm(n.text).contains(needleLower) || norm(n.contentDescription).contains(needleLower)) {
                return true;
            }
        }
        return false;
    }

    private static String stripAt(String raw) {
        if (raw == null) return "";
        return raw.trim().replaceAll("^@+", "");
    }

    private static String idTail(String viewId) {
        if (viewId == null) return "";
        int slash = viewId.lastIndexOf('/');
        String tail = slash >= 0 ? viewId.substring(slash + 1) : viewId;
        return tail.trim().toLowerCase(Locale.ROOT);
    }

    private static String norm(String s) {
        if (s == null) return "";
        return s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static boolean equalsAny(String val, String... candidates) {
        if (val == null || val.isEmpty()) return false;
        for (String c : candidates) {
            if (val.equals(c)) return true;
        }
        return false;
    }

    private static boolean containsAny(String val, String... needles) {
        if (val == null || val.isEmpty()) return false;
        for (String needle : needles) {
            if (val.contains(needle)) return true;
        }
        return false;
    }
}
