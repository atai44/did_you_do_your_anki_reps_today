package com.atai44.ankigate;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Calendar;
import org.junit.Test;

public class LogicTest {
    @Test public void hostOfAnAddressBar() {
        assertEquals("m.youtube.com", WatchService.host("https://m.youtube.com/watch?v=1"));
        assertEquals("youtube.com", WatchService.host("YouTube.com"));
        assertEquals("example.org", WatchService.host("example.org:8080/x"));
        assertEquals("", WatchService.host("how to tie a tie"));
        assertEquals("", WatchService.host("Search or type URL"));
        assertEquals("", WatchService.host(""));
    }

    @Test public void siteMatchesItsSubdomainsOnly() {
        assertTrue(WatchService.onSite("youtube.com", "youtube.com"));
        assertTrue(WatchService.onSite("m.youtube.com", "youtube.com"));
        assertFalse(WatchService.onSite("notyoutube.com", "youtube.com"));
        assertFalse(WatchService.onSite("", "youtube.com"));
    }

    @Test public void typedWebsiteIsReducedToItsDomain() {
        assertEquals("youtube.com", WatchService.domain(" https://www.YouTube.com/feed "));
        assertEquals("", WatchService.domain("youtube"));
    }

    @Test public void behindComparesReviewsDoneWithTimeOfDay() {
        assertEquals(0, Progress.behind(0.5, 0.5), 0.0001);
        assertEquals(0, Progress.behind(0.9, 0.5), 0.0001);
        assertEquals(0.4, Progress.behind(0.3, 0.5), 0.0001);
        assertEquals(1, Progress.behind(0.0, 0.5), 0.0001);
        assertEquals(0.6, Progress.behind(0.7, 1.3), 0.0001);   // past the end of the day, everything is expected
        assertEquals(0, Progress.behind(1.0, 1.3), 0.0001);
    }

    @Test public void backgroundGoesFromWhiteOrGreyToRed() {
        assertEquals(0xFFFFFFFF, Progress.background(0, false));
        assertEquals(0xFFE53935, Progress.background(1, false));
        assertEquals(0xFFF29C9A, Progress.background(0.5, false));
        assertEquals(0xFF3C4043, Progress.background(0, true));
        assertEquals(0xFFC62828, Progress.background(1, true));
    }

    @Test public void barStartsFullAndShrinksAsCardsGetDone() {
        Progress p = new Progress();
        p.names.add("a"); p.remaining.add(3); p.done.add(0);
        p.names.add("b"); p.remaining.add(1); p.done.add(0);
        assertArrayEquals("nothing done: the bar is full", new float[] {0.75f, 0.25f}, p.segments(), 0.0001f);
        p.remaining.set(0, 1); p.done.set(0, 2);
        assertArrayEquals(new float[] {0.25f, 0.25f}, p.segments(), 0.0001f);
        p.done.set(1, -1);   // unknown counts as none done
        assertEquals(-1, p.done());
        assertEquals(2, p.remaining());
        p.remaining.set(0, 0); p.remaining.set(1, 0);
        assertArrayEquals("all done: the bar is empty", new float[] {0f, 0f}, p.segments(), 0.0001f);
    }

    @Test public void timeEstimates() {
        assertEquals("1 min", Progress.eta(10));
        assertEquals("7 min", Progress.eta(420));
        assertEquals("1 h 5 min", Progress.eta(3900));
    }

    @Test public void ankiDayStartsAtFour() {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.MARCH, 10, 3, 30, 0);
        assertEquals("2026-03-09", Stats.dayKey(c.getTimeInMillis()));
        c.set(2026, Calendar.MARCH, 10, 4, 30, 0);
        assertEquals("2026-03-10", Stats.dayKey(c.getTimeInMillis()));
    }

    @Test public void durations() {
        assertEquals("8m", Stats.duration(8 * 60_000L));
        assertEquals("5h 12m", Stats.duration((5 * 60 + 12) * 60_000L));
        assertEquals("3d 4h", Stats.duration((3 * 24 * 60 + 4 * 60 + 9) * 60_000L));
    }

    @Test public void onlyOldAnkiDroidNeedsUpdating() {
        assertFalse(Anki.refreshesAfterOutsideAnswers("2.24.0"));
        assertFalse(Anki.refreshesAfterOutsideAnswers("2.20.1"));
        assertTrue(Anki.refreshesAfterOutsideAnswers("2.25.0"));
        assertTrue(Anki.refreshesAfterOutsideAnswers("2.25.3"));
        assertTrue(Anki.refreshesAfterOutsideAnswers("3.0"));
        assertTrue(Anki.refreshesAfterOutsideAnswers(""));
    }

    @Test public void intervalsCanBeFractionsOfAMinute() {
        assertEquals("1 card every 0.5 min", new Prefs.Target(false, "a", "A", 0.5, 1).modeLabel());
        assertEquals("3 cards every 15 min", new Prefs.Target(false, "a", "A", 15, 3).modeLabel());
        assertEquals("2 cards every tap", new Prefs.Target(false, "a", "A", Prefs.Target.EVERY_TAP, 2).modeLabel());
        assertEquals("until reviews are done", new Prefs.Target(false, "a", "A", Prefs.Target.UNTIL_DONE, 2).modeLabel());
    }

    @Test public void chartNumbers() {
        java.util.List<int[]> days = java.util.Arrays.asList(new int[] {1, 2}, new int[] {0, 0}, new int[] {4, 0});
        org.junit.Assert.assertArrayEquals(new long[] {13, 13, 17}, Charts.cumulative(10, days));
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.MARCH, 10, 23, 30);
        long late = c.getTimeInMillis();
        c.set(Calendar.HOUR_OF_DAY, 7);
        int[] hours = Charts.hours(java.util.Arrays.asList(late, late, c.getTimeInMillis()));
        assertEquals(2, hours[23]);
        assertEquals(1, hours[7]);
        assertEquals("1 minute 5 seconds", Stats.clock(65_000));
        assertEquals("0 seconds", Stats.clock(0));
        assertEquals(0xFF1E88E5, ColorPicker.parse("#1e88e5"));
        assertEquals(0, ColorPicker.parse("blue"));
        assertEquals("#1E88E5", ColorPicker.hex(0xFF1E88E5));
        assertEquals("2 days 3 hours 0 minutes 0 seconds", Stats.clock((51 * 3600) * 1000L));
    }
}
