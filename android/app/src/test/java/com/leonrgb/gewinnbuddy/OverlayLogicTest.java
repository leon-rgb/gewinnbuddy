package com.leonrgb.gewinnbuddy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class OverlayLogicTest {

    @Test
    public void normalizesHandlesAndStripsUrls() {
        assertEquals("@anna_test", OverlayLogic.normalizeHandle("anna_test"));
        assertEquals("@max.m", OverlayLogic.normalizeHandle("  @max.m, "));
        assertEquals("@lisa_99", OverlayLogic.normalizeHandle("https://www.instagram.com/lisa_99/?igsh=123"));
        assertEquals("", OverlayLogic.normalizeHandle("https://instagram.com/p/ABC123/"));
    }

    @Test
    public void rotatesFriendsFairlyAndExcludesOrganizers() {
        List<OverlayLogic.FriendItem> friends = Arrays.asList(
            new OverlayLogic.FriendItem("1", "@brand_host", true, true, true, 0, 0L, 0, 0L),
            new OverlayLogic.FriendItem("2", "@paused", true, true, false, 0, 0L, 0, 0L),
            new OverlayLogic.FriendItem("3", "@anna", true, true, true, 1, 200L, 0, 0L),
            new OverlayLogic.FriendItem("4", "@max", true, true, true, 1, 100L, 0, 0L),
            new OverlayLogic.FriendItem("5", "@lisa", true, true, true, 0, 0L, 0, 0L)
        );

        List<OverlayLogic.FriendItem> firstPick = OverlayLogic.pickRotatedFriends(
            friends,
            false,
            2,
            Collections.singletonList("@brand_host"),
            0
        );
        assertEquals(2, firstPick.size());
        assertEquals("@lisa", firstPick.get(0).handle);
        assertEquals("@max", firstPick.get(1).handle);

        List<OverlayLogic.FriendItem> rotatedPick = OverlayLogic.pickRotatedFriends(
            friends,
            false,
            2,
            Collections.singletonList("@brand_host"),
            1
        );
        assertEquals("@max", rotatedPick.get(0).handle);
        assertEquals("@anna", rotatedPick.get(1).handle);
    }

    @Test
    public void composesCommentAndStripsStrayHandles() {
        String cleanBody = OverlayLogic.stripInjectedHandles("Pizza ist mein Favorit! @fake");
        assertEquals("Pizza ist mein Favorit!", cleanBody);

        String finalComment = OverlayLogic.composeComment(
            cleanBody,
            Arrays.asList("@anna_test", "@max_test")
        );
        assertEquals("Pizza ist mein Favorit! @anna_test @max_test", finalComment);
    }

    @Test
    public void computesRollingHourlyStatsAndDuplicates() {
        long now = 1_700_000_000_000L;
        List<OverlayLogic.HistoryItem> history = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            history.add(
                new OverlayLogic.HistoryItem(
                    "h_" + i,
                    now - (20L - i) * 60_000L,
                    "@bella.cucina",
                    "Große Italienische Feinkost-Box"
                )
            );
        }

        OverlayLogic.HourlyStats stats = OverlayLogic.computeHourlyStats(history, 20, now);
        assertEquals(20, stats.countLastHour);
        assertEquals(0, stats.remaining);
        assertTrue(stats.isLimitReached);
        assertEquals(40, stats.nextSlotMinutes);

        OverlayLogic.HistoryItem dup = OverlayLogic.findDuplicate(
            history,
            "@bella.cucina",
            "Italienische Feinkost-Box im Wert von 120 €",
            now
        );
        assertNotNull(dup);

        OverlayLogic.HistoryItem notDup = OverlayLogic.findDuplicate(
            history,
            "@anderer.shop",
            "Kaffeemaschine",
            now
        );
        assertNull(notDup);

        // Older than 60 min does not count toward hourly cap
        OverlayLogic.HourlyStats later = OverlayLogic.computeHourlyStats(
            history,
            20,
            now + 61L * 60_000L
        );
        assertFalse(later.isLimitReached);
        assertEquals(0, later.countLastHour);
    }
}
