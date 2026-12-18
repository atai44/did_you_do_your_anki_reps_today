package com.atai44.ankigate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * End-to-end against a real AnkiDroid install: lock and unlock the device, answer the card
 * in the overlay, and check AnkiDroid recorded the review (the card's reps counter).
 */
@RunWith(AndroidJUnit4.class)
public class UnlockGateTest {
    private static final String PKG = "com.atai44.ankigate";
    private static final Uri BASE = Uri.parse("content://com.ichi2.anki.flashcards");
    private static final long SHOW_TIMEOUT = 60_000;   // AnkiDroid cold start on a slow emulator
    private static final long GONE_TIMEOUT = 30_000;
    private static final long RENDER_TIMEOUT = 180_000;  // WebView renderer start-up under software emulation

    static final int AUTOMATION_FLAGS = android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES;

    static android.app.UiAutomation automation() {
        return InstrumentationRegistry.getInstrumentation().getUiAutomation(AUTOMATION_FLAGS);
    }

    private Context context;
    private ContentResolver cr;
    private UiDevice device;
    private Prefs prefs;

    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        cr = context.getContentResolver();
        // Leave other accessibility services running, so the app and website watcher can be tested.
        androidx.test.uiautomator.Configurator.getInstance().setUiAutomationFlags(AUTOMATION_FLAGS);
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        shell("pm grant " + PKG + " " + Anki.PERMISSION);
        shell("appops set " + PKG + " SYSTEM_ALERT_WINDOW allow");
        shell("settings put system screen_off_timeout 1800000");
        shell("locksettings set-disabled false");   // a swipe lock screen, like most phones
        prefs = new Prefs(context);
        prefs.setRemindMinutes(0);
        prefs.setTargets(Collections.emptyList());
        GateService.stop(context);
        device.pressHome();
    }

    @After public void tearDown() throws Exception {
        prefs.setEnabled(false);
        GateService.stop(context);
        device.waitForIdle();
    }

    @Test public void unlockShowsCardAndAnswerIsRecordedInAnkiDroid() throws Exception {
        long deck = deckWith("unlock", 2);
        enable(deck, 1);
        long before = totalReps(deck);
        long counted = new Stats(context).answered(Trigger.UNLOCK);

        unlock();
        assertNotNull("card should cover the screen after unlock", device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        assertTrue("the card's deck is named", device.hasObject(By.textContains("GateTest::unlock")));
        assertTrue("question text should render", device.wait(Until.hasObject(By.textContains("Question unlock")), RENDER_TIMEOUT));
        screenshot("1-question");

        device.pressBack();
        device.pressHome();
        assertNotNull("Back/Home must not dismiss the card", device.wait(Until.findObject(By.text("Show answer")), 5_000));

        device.findObject(By.text("Show answer")).click();
        UiObject2 good = device.wait(Until.findObject(easeButton("Good")), 10_000);
        assertNotNull(good);
        assertTrue("answer text should render", device.wait(Until.hasObject(By.textContains("Answer unlock")), RENDER_TIMEOUT));
        screenshot("2-answer");
        good.click();

        assertTrue("overlay should close after the review", device.wait(Until.gone(By.text("Show answer")), GONE_TIMEOUT));
        assertTrue(device.wait(Until.gone(easeButton("Good")), GONE_TIMEOUT));
        assertEquals("AnkiDroid should have recorded exactly one review", before + 1, settledReps(deck, before + 1));
        assertEquals("and Anki Jail counts it as an unlock review", counted + 1, new Stats(context).answered(Trigger.UNLOCK));
    }

    @Test public void undoTakesBackTheLastAnswer() throws Exception {
        long deck = deckWith("undo", 2);
        enable(deck, 1);
        ReviewOverlay.UNDO_MS = 30_000;   // the emulator is too slow to catch the usual few seconds
        long before = totalReps(deck);

        unlock();
        assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        device.findObject(By.text("Show answer")).click();
        device.wait(Until.findObject(easeButton("Again")), 10_000).click();
        UiObject2 undo = device.wait(Until.findObject(By.text("Undo")), 20_000);
        assertNotNull("Undo is offered once the session closes", undo);
        undo.click();
        assertNotNull("the card is back", device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        Thread.sleep(ReviewOverlay.UNDO_MS + 2_000);
        assertEquals("the answer taken back never reached AnkiDroid", before, totalReps(deck));

        device.findObject(By.text("Show answer")).click();
        device.wait(Until.findObject(easeButton("Good")), 10_000).click();
        assertTrue(device.wait(Until.gone(easeButton("Good")), GONE_TIMEOUT));
        assertEquals("the second answer is the one recorded", before + 1, settledReps(deck, before + 1));
        assertTrue("Undo goes away by itself", device.wait(Until.gone(By.text("Undo")), ReviewOverlay.UNDO_MS + 10_000));
        ReviewOverlay.UNDO_MS = 4_000;
    }

    @Test public void cardsPerUnlockAreAllRequired() throws Exception {
        long deck = deckWith("multi", 3);
        enable(deck, 2);
        long before = totalReps(deck);

        unlock();
        for (int i = 1; i <= 2; i++) {
            assertNotNull(device.wait(Until.findObject(By.textEndsWith(i + " / 2")), SHOW_TIMEOUT));
            device.findObject(By.text("Show answer")).click();
            UiObject2 easy = device.wait(Until.findObject(easeButton("Easy")), 10_000);
            easy.click();
            device.wait(Until.gone(By.textEndsWith(i + " / 2")), GONE_TIMEOUT);
        }
        assertTrue(device.wait(Until.gone(By.text("Show answer")), GONE_TIMEOUT));
        assertEquals(before + 2, settledReps(deck, before + 2));
    }

    @Test public void everyUnlockAsksAgain() throws Exception {
        long deck = deckWith("again", 3);
        enable(deck, 1);
        long before = totalReps(deck);
        for (int i = 0; i < 2; i++) {
            unlock();
            assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
            device.findObject(By.text("Show answer")).click();
            device.wait(Until.findObject(easeButton("Easy")), 10_000).click();
            assertTrue(device.wait(Until.gone(easeButton("Easy")), GONE_TIMEOUT));
        }
        assertEquals(before + 2, settledReps(deck, before + 2));
    }

    @Test public void holdToSkipNeedsALongHoldAndRecordsNothing() throws Exception {
        long deck = deckWith("skip", 1);
        enable(deck, 1);
        long before = totalReps(deck);

        unlock();
        assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        BySelector skip = By.text("Skip");
        device.findObject(skip).click();
        device.findObject(skip).longClick();
        device.findObject(skip).click(3_000);
        assertNotNull("short holds must not skip", device.wait(Until.findObject(By.text("Show answer")), 3_000));
        device.findObject(skip).click(ReviewOverlay.SKIP_HOLD_MS + 3_000);
        assertTrue(device.wait(Until.gone(By.text("Show answer")), GONE_TIMEOUT));
        assertEquals(before, totalReps(deck));
    }

    @Test public void intervalsFollowTheSetting() throws Exception {
        long deck = deckWith("times", 2);
        enable(deck, 1);
        prefs.setShowIntervals(false);
        try {
            unlock();
            assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
            device.findObject(By.text("Show answer")).click();
            assertNotNull("plain label when intervals are off", device.wait(Until.findObject(By.text("Good")), 10_000));
            device.findObject(By.text("Good")).click();
            assertTrue(device.wait(Until.gone(By.text("Good")), GONE_TIMEOUT));

            prefs.setShowIntervals(true);
            unlock();
            assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
            device.findObject(By.text("Show answer")).click();
            assertNotNull("interval under the label when on", device.wait(Until.findObject(By.text(Pattern.compile("Good\\n.+"))), 10_000));
            device.findObject(easeButton("Good")).click();
            assertTrue(device.wait(Until.gone(easeButton("Good")), GONE_TIMEOUT));
        } finally {
            prefs.setShowIntervals(true);
        }
    }

    @Test public void coversTheWholeScreenIncludingSystemBars() throws Exception {
        long deck = deckWith("cover", 1);
        enable(deck, 1);
        unlock();
        assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        device.waitForIdle();
        Bitmap shot = automation().takeScreenshot();
        int w = shot.getWidth(), h = shot.getHeight();
        int paper = context.getColor(R.color.paper);
        assertColor("status bar area", paper, shot.getPixel(w / 2, 4));
        // The answer buttons run from edge to edge with no gaps, and stop where the navigation bar begins.
        assertColor("navigation bar area", paper, shot.getPixel(w * 3 / 8, h - 4));
        android.graphics.Rect bar = device.findObject(By.text("Show answer")).getVisibleBounds();
        int button = 0xFF202124;
        assertEquals("button starts at the left edge", 0, bar.left);
        assertEquals("button ends at the right edge", w, bar.right);
        assertColor("left edge of the button", button, shot.getPixel(2, bar.centerY()));
        assertColor("right edge of the button", button, shot.getPixel(w - 3, bar.centerY()));
        assertColor("bottom of the button", button, shot.getPixel(w / 2, bar.bottom - 3));
        device.findObject(By.text("Show answer")).click();
        device.wait(Until.findObject(easeButton("Good")), 10_000);
        shot = automation().takeScreenshot();
        assertColor("Again reaches the left edge", CardHtml.color("Again"), shot.getPixel(2, bar.centerY()));
        assertColor("Easy reaches the right edge", CardHtml.color("Easy"), shot.getPixel(w - 3, bar.centerY()));
        assertColor("navigation bar area", paper, shot.getPixel(w * 3 / 8, h - 4));
        screenshot("buttons");
        device.findObject(easeButton("Good")).click();
        assertTrue(device.wait(Until.gone(easeButton("Good")), GONE_TIMEOUT));
    }

    /**
     * Regression: cards must look the way the note type makes them look. This front template
     * hides the reading and the example sentence with CSS (as many Japanese decks do) and uses
     * a script; the plain-text renderer showed everything.
     */
    @Test public void cardsUseTheNoteTypesTemplateStylingAndScripts() throws Exception {
        long deck = deckWith("style", 0);
        long mid = japaneseNoteType();
        ContentValues note = new ContentValues();
        note.put("mid", mid);
        note.put("flds", "食べる\u001fたべる\u001f寿司を食べる\u001fto eat");
        note.put("tags", "gatetest");
        assertEquals(1, cr.bulkInsert(Uri.withAppendedPath(BASE, "notes").buildUpon().appendQueryParameter("deckId", Long.toString(deck)).build(), new ContentValues[] {note}));
        exportPages(deck);
        enable(deck, 1);

        unlock();
        assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        boolean rendered = device.wait(Until.hasObject(By.text("script ran")), RENDER_TIMEOUT);
        if (!rendered && !device.hasObject(By.clazz("android.webkit.WebView"))) {
            // The WebView renderer crashed (it can't run under software-emulated x86) and the overlay fell back to text.
            device.findObject(By.text("Show answer")).click();
            device.wait(Until.findObject(easeButton("Good")), 10_000).click();
            assertTrue(device.wait(Until.gone(easeButton("Good")), GONE_TIMEOUT));
            Assume.assumeTrue("WebView unavailable on this device", false);
        }
        assertTrue("template script ran", rendered);
        assertTrue("front shows the expression", device.hasObject(By.textContains("食べる")));
        assertFalse("reading hidden on the front", device.hasObject(By.textContains("たべる")));
        assertFalse("sentence hidden on the front", device.hasObject(By.textContains("寿司")));
        screenshot("3-styled-front");

        device.findObject(By.text("Show answer")).click();
        assertTrue("reading shown on the back", device.wait(Until.hasObject(By.textContains("たべる")), RENDER_TIMEOUT));
        assertTrue(device.hasObject(By.textContains("to eat")));
        screenshot("4-styled-back");
        device.findObject(easeButton("Good")).click();
        assertTrue(device.wait(Until.gone(easeButton("Good")), GONE_TIMEOUT));
    }

    /**
     * AnkiDroid left open on a card while Anki Jail answers that same card: going back to
     * AnkiDroid must move on to the next card, and answering there must be recorded.
     */
    @Test public void ankiDroidLeftOpenOnTheSameCardStillWorks() throws Exception {
        long deck = deckWith("open", 3);
        ContentValues sel = new ContentValues();
        sel.put("deck_id", deck);
        assertEquals(1, cr.update(Uri.withAppendedPath(BASE, "selected_deck"), sel, null, null));
        device.wakeUp();
        shell("wm dismiss-keyguard");
        Thread.sleep(2_000);
        context.startActivity(new android.content.Intent().setClassName("com.ichi2.anki", "com.ichi2.anki.Reviewer")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        assertNotNull("AnkiDroid reviewer open", device.wait(Until.findObject(By.pkg("com.ichi2.anki").text(Pattern.compile("(?i)show answer"))), SHOW_TIMEOUT));
        screenshot("open-1-ankidroid");

        enable(deck, 1);
        GateService.show(context, Trigger.MANUAL);
        assertNotNull(device.wait(Until.findObject(By.pkg(PKG).text("Show answer")), SHOW_TIMEOUT));
        device.findObject(By.pkg(PKG).text("Show answer")).click();
        device.wait(Until.findObject(easeButton("Good")), 10_000).click();
        assertTrue(device.wait(Until.gone(By.pkg(PKG).text(Pattern.compile("Good.*", Pattern.DOTALL))), GONE_TIMEOUT));
        assertEquals("Anki Jail answered the first card", 1, totalReps(deck));

        // Back to AnkiDroid, which was showing that same card.
        context.startActivity(context.getPackageManager().getLaunchIntentForPackage("com.ichi2.anki")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        UiObject2 show = device.wait(Until.findObject(By.pkg("com.ichi2.anki").text(Pattern.compile("(?i)show answer"))), SHOW_TIMEOUT);
        assertNotNull(show);
        Thread.sleep(5_000);
        screenshot("open-2-back");
        device.findObject(By.pkg("com.ichi2.anki").text(Pattern.compile("(?i)show answer"))).click();
        UiObject2 good = device.wait(Until.findObject(By.pkg("com.ichi2.anki").text(Pattern.compile("(?i)good.*", Pattern.DOTALL))), 30_000);
        assertNotNull(good);
        good.click();
        Thread.sleep(8_000);
        screenshot("open-3-answered");
        device.dumpWindowHierarchy(new File(context.getExternalFilesDir("screens"), "open-3.xml"));
        assertEquals("AnkiDroid recorded its answer too", 2, totalReps(deck));
    }

    @Test public void worksWithNoLockScreen() throws Exception {
        long deck = deckWith("nolock", 1);
        enable(deck, 1);
        shell("locksettings set-disabled true");
        try {
            unlock();
            assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
            device.findObject(By.text("Show answer")).click();
            device.wait(Until.findObject(easeButton("Good")), 10_000).click();
            assertTrue(device.wait(Until.gone(easeButton("Good")), GONE_TIMEOUT));
        } finally {
            shell("locksettings set-disabled false");
        }
    }

    @Test public void deckPriorityTakesTheFirstDeckWithCardsDue() throws Exception {
        long empty = deckWith("prioEmpty", 0);
        long low = deckWith("prioLow", 1);
        long high = deckWith("prioHigh", 1);
        enable(low, 1);
        prefs.setDecks(Arrays.asList(empty, high, low));

        unlock();
        assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        assertTrue("first deck with cards due wins", device.wait(Until.hasObject(By.textContains("Question prioHigh")), RENDER_TIMEOUT));
        device.findObject(By.text("Show answer")).click();
        device.wait(Until.findObject(easeButton("Easy")), 10_000).click();
        assertTrue(device.wait(Until.gone(easeButton("Easy")), GONE_TIMEOUT));

        unlock();
        assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        boolean shownLow = device.wait(Until.hasObject(By.textContains("Question prioLow")), RENDER_TIMEOUT);
        if (!shownLow) { screenshot("prio-2"); device.dumpWindowHierarchy(new File(context.getExternalFilesDir("screens"), "prio-2.xml")); }
        assertTrue("then the next deck in order", shownLow);
        device.findObject(By.text("Show answer")).click();
        device.wait(Until.findObject(easeButton("Easy")), 10_000).click();
        assertTrue(device.wait(Until.gone(easeButton("Easy")), GONE_TIMEOUT));
    }

    @Test public void nothingDueNeverBlocks() throws Exception {
        long deck = deckWith("empty", 0);
        enable(deck, 1);
        unlock();
        assertNull(device.wait(Until.findObject(By.text("Show answer")), 20_000));
    }

    @Test public void turnedOffNeverBlocks() throws Exception {
        long deck = deckWith("off", 1);
        prefs.setDecks(Collections.singletonList(deck));
        prefs.setEnabled(false);
        unlock();
        assertNull(device.wait(Until.findObject(By.text("Show answer")), 20_000));
    }

    @Test public void reminderIsClearedByReviewingAndComesBackWhenDismissed() throws Exception {
        long deck = deckWith("remind", 3);
        enable(deck, 1);
        prefs.setRemindMinutes(60);
        prefs.setRemindCards(2);
        shell("pm grant " + PKG + " android.permission.POST_NOTIFICATIONS");
        android.app.NotificationManager nm = context.getSystemService(android.app.NotificationManager.class);
        long before = totalReps(deck);

        context.sendBroadcast(new android.content.Intent(context, Reminder.class).setAction("com.atai44.ankigate.REMIND"));
        assertTrue("reminder is posted", waitForReminder(nm, true));

        // Swiping it away (the system then sends its delete intent) brings it straight back.
        nm.cancel(2);
        context.sendBroadcast(new android.content.Intent(context, Reminder.class).setAction("com.atai44.ankigate.REMINDER_DISMISSED"));
        assertTrue("reminder comes back after being dismissed", waitForReminder(nm, true));

        // Tapping it opens a review of the chosen number of cards; finishing clears it.
        context.startActivity(new android.content.Intent(context, ReviewActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        for (int i = 0; i < 2; i++) {
            assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
            assertTrue("reminder stays until the reviews are done", waitForReminder(nm, true));
            device.findObject(By.text("Show answer")).click();
            device.wait(Until.findObject(easeButton("Good")), 10_000).click();
            assertTrue(device.wait(Until.gone(easeButton("Good")), GONE_TIMEOUT));
        }
        assertTrue(device.wait(Until.gone(By.text("Show answer")), GONE_TIMEOUT));
        assertEquals(before + 2, settledReps(deck, before + 2));
        assertTrue("reminder is cleared by the review", waitForReminder(nm, false));
    }

    private static boolean waitForReminder(android.app.NotificationManager nm, boolean present) throws Exception {
        for (int i = 0; i < 40; i++) {
            boolean found = false;
            for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) found |= n.getId() == 2;
            if (found == present) return true;
            Thread.sleep(500);
        }
        return false;
    }

    @Test public void chosenAppAsksForReviewsUntilDoneAndCanBeLeft() throws Exception {
        long deck = deckWith("app", 2);
        enable(deck, 1);
        String settings = "com.android.deskclock";   // not Settings: Android hides other apps' overlays over that
        prefs.setTargets(Collections.singletonList(new Prefs.Target(false, settings, "Clock", Prefs.Target.UNTIL_DONE, 1)));
        String before = watcherOn(true);
        try {
            long reps = totalReps(deck);
            shell("monkey -p " + settings + " -c android.intent.category.LAUNCHER 1");
            assertNotNull("opening the app asks for a review", device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
            assertNotNull(device.findObject(By.text("Leave")));
            device.findObject(By.text("Leave")).click();
            assertTrue(device.wait(Until.gone(By.text("Show answer")), GONE_TIMEOUT));
            assertTrue("Leave goes to the home screen", device.wait(Until.gone(By.pkg(settings).depth(0)), 20_000));
            assertEquals(reps, totalReps(deck));

            shell("monkey -p " + settings + " -c android.intent.category.LAUNCHER 1");
            for (int i = 0; i < 2; i++) {   // until done: both due cards, though "cards per unlock" is 1
                assertNotNull("coming back asks again", device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
                device.findObject(By.text("Show answer")).click();
                device.wait(Until.findObject(easeButton("Easy")), 10_000).click();
                assertTrue(device.wait(Until.gone(easeButton("Easy")), GONE_TIMEOUT));
            }
            assertTrue(device.wait(Until.gone(By.text("Show answer")), GONE_TIMEOUT));
            assertEquals(reps + 2, totalReps(deck));
            assertNotNull("with nothing due the app can be used", device.wait(Until.findObject(By.pkg(settings).depth(0)), 20_000));
        } finally {
            shell("settings put secure enabled_accessibility_services '" + before + "'");
            device.pressHome();
        }
    }

    @Test public void everyTapModeAsksAfterATap() throws Exception {
        long deck = deckWith("tap", 2);
        enable(deck, 1);
        String settings = "com.android.deskclock";   // not Settings: Android hides other apps' overlays over that
        prefs.setTargets(Collections.singletonList(new Prefs.Target(false, settings, "Clock", Prefs.Target.EVERY_TAP, 1)));
        String before = watcherOn(true);
        try {
            shell("monkey -p " + settings + " -c android.intent.category.LAUNCHER 1");
            assertNotNull(device.wait(Until.findObject(By.pkg(settings).depth(0)), 30_000));
            assertNull("just opening it asks for nothing", device.wait(Until.findObject(By.text("Show answer")), 8_000));
            device.click(device.getDisplayWidth() / 2, device.getDisplayHeight() / 2);
            assertNotNull("a tap asks for a review", device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
            device.findObject(By.text("Show answer")).click();
            device.wait(Until.findObject(easeButton("Easy")), 10_000).click();
            assertTrue(device.wait(Until.gone(easeButton("Easy")), GONE_TIMEOUT));
            assertNull("answering isn't itself a tap that asks again", device.wait(Until.findObject(By.text("Show answer")), 8_000));
            device.pressHome();   // on a real phone this is a tap on the navigation bar
            device.click(device.getDisplayWidth() / 2, device.getDisplayHeight() / 3);
            assertNull("taps after leaving the app ask for nothing", device.wait(Until.findObject(By.text("Show answer")), 8_000));
        } finally {
            shell("settings put secure enabled_accessibility_services '" + before + "'");
            device.pressHome();
        }
    }

    /** Switches the app/website watcher on; returns the previous setting so it can be put back. */
    private String watcherOn(boolean on) throws Exception {
        String before = android.provider.Settings.Secure.getString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        shell("settings put secure enabled_accessibility_services " + PKG + "/" + PKG + ".WatchService");
        shell("settings put secure accessibility_enabled 1");
        device.wakeUp();
        shell("wm dismiss-keyguard");
        device.pressHome();
        for (int i = 0; i < 40 && !WatchService.enabled(context); i++) Thread.sleep(250);
        Thread.sleep(3_000);
        return before == null ? "" : before;
    }

    // --- helpers ---

    private void enable(long deck, int cards) throws Exception {
        prefs.setDecks(Collections.singletonList(deck));
        prefs.setCardsPerUnlock(cards);
        prefs.setEnabled(true);
        GateService.start(context);
        Thread.sleep(3_000);
    }

    /** A real lock/unlock cycle: screen off, screen on, dismiss the (swipe) keyguard. */
    private void unlock() throws Exception {
        device.sleep();
        Thread.sleep(1_500);
        device.wakeUp();
        Thread.sleep(1_000);
        shell("wm dismiss-keyguard");
    }

    private static BySelector easeButton(String label) {
        return By.text(Pattern.compile(label + "(\\n.*)?", Pattern.DOTALL));
    }

    private long deckWith(String tag, int notes) throws Exception {
        String name = "GateTest::" + tag + System.currentTimeMillis();
        ContentValues d = new ContentValues();
        d.put("deck_name", name);
        Uri deckUri = cr.insert(Uri.withAppendedPath(BASE, "decks"), d);
        long deck = Long.parseLong(deckUri.getLastPathSegment());
        if (notes == 0) return deck;
        ContentValues[] values = new ContentValues[notes];
        for (int i = 0; i < notes; i++) {
            values[i] = new ContentValues();
            values[i].put("mid", basicModel());
            values[i].put("flds", "Question " + tag + " " + i + "\u001fAnswer " + tag + " " + i);
            values[i].put("tags", "gatetest");
        }
        assertEquals(notes, cr.bulkInsert(Uri.withAppendedPath(BASE, "notes").buildUpon().appendQueryParameter("deckId", Long.toString(deck)).build(), values));
        return deck;
    }

    /** Fields Expression, Reading, Sentence, Meaning; front hides Reading and Sentence with CSS. */
    private long japaneseNoteType() {
        ContentValues m = new ContentValues();
        m.put("name", "GateTest Japanese " + System.currentTimeMillis());
        m.put("field_names", "Expression\u001fReading\u001fSentence\u001fMeaning");
        m.put("num_cards", 1);
        m.put("css", ".card{font-size:28px;text-align:center}.reading,.sentence{display:none}"
                + ".back .reading,.back .sentence{display:block}");
        Uri model = cr.insert(Uri.withAppendedPath(BASE, "models"), m);
        long mid = Long.parseLong(model.getLastPathSegment());
        ContentValues t = new ContentValues();
        t.put("question_format", "<div class=expr>{{Expression}}</div><div class=reading>{{Reading}}</div>"
                + "<div class=sentence>{{Sentence}}</div><div id=js></div>"
                + "<script>document.getElementById('js').textContent='script ran';</script>");
        t.put("answer_format", "<div class=back><div class=expr>{{Expression}}</div><hr id=answer>"
                + "<div class=reading>{{Reading}}</div><div class=sentence>{{Sentence}}</div><div>{{Meaning}}</div></div>");
        assertTrue(cr.update(Uri.withAppendedPath(BASE, "models/" + mid + "/templates/0"), t, null, null) > 0);
        return mid;
    }

    /** Saves the exact pages the overlay will load, so they can also be checked in a desktop browser. */
    private void exportPages(long deck) throws Exception {
        Anki.Card c = new Anki(context).nextCard(deck);
        File dir = context.getExternalFilesDir("pages");
        try (java.io.FileWriter f = new java.io.FileWriter(new File(dir, "front.html"))) {
            f.write(CardHtml.page(c.question, c.css, c.ord, false, false));
        }
        try (java.io.FileWriter f = new java.io.FileWriter(new File(dir, "back.html"))) {
            f.write(CardHtml.page(c.answer, c.css, c.ord, false, true));
        }
    }

    private static void assertColor(String where, int expected, int actual) {
        int d = Math.abs(Color.red(expected) - Color.red(actual)) + Math.abs(Color.green(expected) - Color.green(actual))
                + Math.abs(Color.blue(expected) - Color.blue(actual));
        assertTrue(where + " should be #" + Integer.toHexString(expected) + ", was #" + Integer.toHexString(actual), d < 24);
    }

    private long basicModel() {
        try (Cursor c = cr.query(Uri.withAppendedPath(BASE, "models"), new String[] {"_id", "name"}, null, null, null)) {
            while (c.moveToNext()) if ("Basic".equals(c.getString(1))) return c.getLong(0);
        }
        throw new AssertionError("No Basic note type in AnkiDroid");
    }

    /** Sum of AnkiDroid's own `reps` counter over all cards in the deck. */
    /** Answers are held back for a moment in case of Undo: wait for AnkiDroid's count to get there. */
    private long settledReps(long deck, long expected) throws Exception {
        long until = System.currentTimeMillis() + ReviewOverlay.UNDO_MS + 20_000;
        while (totalReps(deck) != expected && System.currentTimeMillis() < until) Thread.sleep(500);
        return totalReps(deck);
    }

    private long totalReps(long deck) {
        long total = 0;
        List<Long> notes = new ArrayList<>();
        try (Cursor c = cr.query(Uri.withAppendedPath(BASE, "notes"), new String[] {"_id"}, "tag:gatetest", null, null)) {
            while (c.moveToNext()) notes.add(c.getLong(0));
        }
        for (long nid : notes) {
            try (Cursor c = cr.query(Uri.withAppendedPath(BASE, "notes/" + nid + "/cards"), new String[] {"deck_id", "reps"}, null, null, null)) {
                while (c.moveToNext()) if (c.getLong(0) == deck) total += c.getLong(1);
            }
        }
        return total;
    }

    private void screenshot(String name) {
        File dir = context.getExternalFilesDir("screens");
        device.takeScreenshot(new File(dir, name + ".png"));
    }

    private static void shell(String cmd) throws Exception {
        ParcelFileDescriptor pfd = automation().executeShellCommand(cmd);
        try (InputStream in = new FileInputStream(pfd.getFileDescriptor())) {
            byte[] buf = new byte[1024];
            while (in.read(buf) != -1) { }
        }
    }
}
