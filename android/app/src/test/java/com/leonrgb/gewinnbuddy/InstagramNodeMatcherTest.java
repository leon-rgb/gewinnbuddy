package com.leonrgb.gewinnbuddy;

import static org.junit.Assert.assertEquals;

import com.leonrgb.gewinnbuddy.InstagramNodeMatcher.MatchResult;
import com.leonrgb.gewinnbuddy.InstagramNodeMatcher.MatchStatus;
import com.leonrgb.gewinnbuddy.InstagramNodeMatcher.NodeSnapshot;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class InstagramNodeMatcherTest {

    private static final int W = 1080;
    private static final int H = 2400;

    private static NodeSnapshot node(
        int idx,
        String id,
        String cls,
        String text,
        String desc,
        String hint,
        boolean clickable,
        boolean enabled,
        boolean selected,
        boolean editable,
        int left,
        int top,
        int right,
        int bottom
    ) {
        return new NodeSnapshot(
            idx,
            id,
            cls,
            text,
            desc,
            hint,
            clickable,
            enabled,
            selected,
            editable,
            true,
            left,
            top,
            right,
            bottom
        );
    }

    @Test
    public void likeButtonMatchesFeedHeartIgnoresCountsAndCommentLikesAndDetectsAlreadyLiked() {
        List<NodeSnapshot> nodes = Arrays.asList(
            node(0, "com.instagram.android:id/row_comment_like_button", "ImageView", "", "Gefällt mir", "", true, true, false, false, 950, 1700, 1020, 1770),
            node(1, "com.instagram.android:id/like_count", "TextView", "142 Likes", "142 Likes", "", true, true, false, false, 40, 1450, 220, 1500),
            node(2, "com.instagram.android:id/row_feed_button_like", "ImageView", "", "Gefällt mir", "", true, true, false, false, 36, 1320, 120, 1400)
        );
        MatchResult found = InstagramNodeMatcher.findLikeButton(nodes, W, H);
        assertEquals(MatchStatus.FOUND, found.status);
        assertEquals(2, found.nodeIndex);

        List<NodeSnapshot> alreadySelected = Collections.singletonList(
            node(0, "com.instagram.android:id/row_feed_button_like", "ImageView", "", "Gefällt mir nicht mehr", "", true, true, true, false, 36, 1320, 120, 1400)
        );
        assertEquals(MatchStatus.ALREADY_DONE, InstagramNodeMatcher.findLikeButton(alreadySelected, W, H).status);

        List<NodeSnapshot> englishLiked = Collections.singletonList(
            node(0, "com.instagram.android:id/ufi_like_button", "ImageView", "", "Liked", "", true, true, false, false, 36, 1320, 120, 1400)
        );
        assertEquals(MatchStatus.ALREADY_DONE, InstagramNodeMatcher.findLikeButton(englishLiked, W, H).status);

        // "123 Likes" without real like icon must NOT return ALREADY_DONE or FOUND
        List<NodeSnapshot> countOnly = Collections.singletonList(
            node(0, "com.instagram.android:id/textview_likes", "TextView", "123 Likes", "123 Likes", "", true, true, false, false, 40, 1450, 220, 1500)
        );
        assertEquals(MatchStatus.NOT_FOUND, InstagramNodeMatcher.findLikeButton(countOnly, W, H).status);
    }

    @Test
    public void saveButtonDetectsFeedSaveAlreadySavedAndReelsMoreMenu() {
        List<NodeSnapshot> feedNodes = Arrays.asList(
            node(0, "com.instagram.android:id/row_feed_button_like", "ImageView", "", "Gefällt mir", "", true, true, false, false, 36, 1320, 120, 1400),
            node(1, "com.instagram.android:id/row_feed_button_save", "ImageView", "", "Speichern", "", true, true, false, false, 960, 1320, 1044, 1400)
        );
        MatchResult save = InstagramNodeMatcher.findSaveButton(feedNodes, W, H);
        assertEquals(MatchStatus.FOUND, save.status);
        assertEquals(1, save.nodeIndex);

        List<NodeSnapshot> savedNodes = Collections.singletonList(
            node(0, "com.instagram.android:id/save_button", "ImageView", "", "Aus „Gespeichert“ entfernen", "", true, true, false, false, 960, 1320, 1044, 1400)
        );
        assertEquals(MatchStatus.ALREADY_DONE, InstagramNodeMatcher.findSaveButton(savedNodes, W, H).status);

        List<NodeSnapshot> reelsNodes = Collections.singletonList(
            node(0, "com.instagram.android:id/clips_ufi_more_button", "ImageView", "", "Weitere Optionen", "", true, true, false, false, 960, 1900, 1044, 1980)
        );
        MatchResult more = InstagramNodeMatcher.findMoreOptionsButton(reelsNodes, W, H);
        assertEquals(MatchStatus.FOUND, more.status);
        assertEquals(0, more.nodeIndex);
    }

    @Test
    public void followMatchersGuardAgainstSuggestionsAndDetectAlreadyFollowing() {
        List<NodeSnapshot> profileNodes = Arrays.asList(
            node(0, "com.instagram.android:id/profile_header_follow_button", "Button", "Folgen", "Folgen", "", true, true, false, false, 40, 620, 500, 710),
            node(1, "", "TextView", "Vorschläge für dich", "", "", false, true, false, false, 40, 1520, 500, 1580),
            node(2, "", "Button", "Folgen", "Folgen", "", true, true, false, false, 60, 1650, 340, 1730)
        );
        MatchResult profileFollow = InstagramNodeMatcher.findProfileFollowButton(profileNodes, W, H);
        assertEquals(MatchStatus.FOUND, profileFollow.status);
        assertEquals(0, profileFollow.nodeIndex);

        List<NodeSnapshot> alreadyFollowingProfile = Collections.singletonList(
            node(0, "com.instagram.android:id/profile_header_follow_button", "Button", "Gefolgt", "Gefolgt", "", true, true, false, false, 40, 620, 500, 710)
        );
        assertEquals(MatchStatus.ALREADY_DONE, InstagramNodeMatcher.findProfileFollowButton(alreadyFollowingProfile, W, H).status);

        // Suggested button below cutoff must be rejected even if handle matches
        List<NodeSnapshot> inlineWithSuggestions = Arrays.asList(
            node(0, "", "TextView", "bella.cucina", "", "", false, true, false, false, 140, 320, 480, 380),
            node(1, "", "TextView", "Vorschläge für dich", "", "", false, true, false, false, 40, 900, 500, 960),
            node(2, "", "Button", "Folgen", "", "", true, true, false, false, 60, 1050, 300, 1120)
        );
        assertEquals(
            MatchStatus.NOT_FOUND,
            InstagramNodeMatcher.findInlineFollowButton(inlineWithSuggestions, "@bella.cucina", W, H).status
        );
    }

    @Test
    public void commentMatchersFindIconInputAndEnabledPostButton() {
        List<NodeSnapshot> postNodes = Arrays.asList(
            node(0, "com.instagram.android:id/row_feed_button_comment", "ImageView", "", "Kommentieren", "", true, true, false, false, 150, 1320, 230, 1400),
            node(1, "com.instagram.android:id/search_bar", "EditText", "", "", "Suchen", true, true, false, true, 40, 120, 900, 220),
            node(2, "com.instagram.android:id/layout_comment_thread_edittext", "EditText", "", "", "Kommentar hinzufügen...", true, true, false, true, 120, 2120, 840, 2240),
            node(3, "com.instagram.android:id/layout_comment_thread_post_button", "TextView", "Posten", "Posten", "", true, true, false, false, 860, 2120, 1040, 2240)
        );

        assertEquals(0, InstagramNodeMatcher.findCommentButton(postNodes, W, H).nodeIndex);
        assertEquals(2, InstagramNodeMatcher.findCommentInput(postNodes, W, H).nodeIndex);
        assertEquals(3, InstagramNodeMatcher.findCommentPostButton(postNodes, W, H).nodeIndex);
    }

    @Test
    public void storyAndDmMatchersAvoidTopStoriesTrayAndCloseFriends() {
        List<NodeSnapshot> shareSheet = Arrays.asList(
            node(0, "", "TextView", "Story", "Story", "", true, true, false, false, 40, 220, 200, 380), // Top tray must be ignored
            node(1, "com.instagram.android:id/search_edit_text", "EditText", "", "", "Suchen", true, true, false, true, 40, 1050, 1040, 1150),
            node(2, "", "TextView", "anna_freundin", "", "", false, true, false, false, 160, 1350, 600, 1430),
            node(3, "", "Button", "Zur Story hinzufügen", "Zur Story hinzufügen", "", true, true, false, false, 40, 1950, 320, 2120),
            node(4, "com.instagram.android:id/direct_send_button", "Button", "Senden", "Senden", "", true, true, false, false, 40, 2160, 1040, 2280)
        );

        assertEquals(3, InstagramNodeMatcher.findAddToStoryButton(shareSheet, W, H).nodeIndex);
        assertEquals(1, InstagramNodeMatcher.findShareSheetSearchInput(shareSheet, W, H).nodeIndex);
        assertEquals(2, InstagramNodeMatcher.findDmRecipientMatch(shareSheet, "anna_freundin", W, H).nodeIndex);
        assertEquals(4, InstagramNodeMatcher.findDmSendButton(shareSheet, W, H).nodeIndex);

        List<NodeSnapshot> storyEditor = Arrays.asList(
            node(0, "", "Button", "Enge Freunde", "Enge Freunde", "", true, true, false, false, 540, 2140, 1040, 2260),
            node(1, "com.instagram.android:id/story_share_button", "Button", "Deine Story", "Deine Story", "", true, true, false, false, 40, 2140, 500, 2260)
        );
        MatchResult publish = InstagramNodeMatcher.findPublishStoryButton(storyEditor, W, H);
        assertEquals(MatchStatus.FOUND, publish.status);
        assertEquals(1, publish.nodeIndex);
    }

    @Test
    public void extractsUniqueFollowTargetHandlesInOrder() {
        OverlayLogic.TaskItem task = new OverlayLogic.TaskItem();
        task.type = "follow";
        task.label = "Folge @brand_one und @partner.two";
        task.detail = "Hauptaccount @brand_one";
        task.targetHandles.add("@brand_one");

        OverlayLogic.OverlayAnalysis analysis = new OverlayLogic.OverlayAnalysis();
        analysis.organizerHandle = "@fallback_org";

        List<String> handles = InstagramNodeMatcher.extractTargetHandlesForFollow(task, analysis);
        assertEquals(Arrays.asList("@brand_one", "@partner.two"), handles);
    }
}
