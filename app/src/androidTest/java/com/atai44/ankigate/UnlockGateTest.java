package com.atai44.ankigate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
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
import java.util.List;
import java.util.regex.Pattern;
import org.junit.After;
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
    private static final long RENDER_TIMEOUT = 60_000;  // WebView renderer start-up under software emulation

    private Context context;
    private ContentResolver cr;
    private UiDevice device;
    private Prefs prefs;

    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        cr = context.getContentResolver();
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        shell("pm grant " + PKG + " " + Anki.PERMISSION);
        shell("appops set " + PKG + " SYSTEM_ALERT_WINDOW allow");
        shell("settings put system screen_off_timeout 1800000");
        shell("locksettings set-disabled false");   // a swipe lock screen, like most phones
        prefs = new Prefs(context);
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

        unlock();
        assertNotNull("card should cover the screen after unlock", device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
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
        assertEquals("AnkiDroid should have recorded exactly one review", before + 1, totalReps(deck));
    }

    @Test public void cardsPerUnlockAreAllRequired() throws Exception {
        long deck = deckWith("multi", 3);
        enable(deck, 2);
        long before = totalReps(deck);

        unlock();
        for (int i = 1; i <= 2; i++) {
            assertNotNull(device.wait(Until.findObject(By.text("Anki review · " + i + " of 2")), SHOW_TIMEOUT));
            device.findObject(By.text("Show answer")).click();
            UiObject2 easy = device.wait(Until.findObject(easeButton("Easy")), 10_000);
            easy.click();
            device.wait(Until.gone(By.text("Anki review · " + i + " of 2")), GONE_TIMEOUT);
        }
        assertTrue(device.wait(Until.gone(By.text("Show answer")), GONE_TIMEOUT));
        assertEquals(before + 2, totalReps(deck));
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
        assertEquals(before + 2, totalReps(deck));
    }

    @Test public void holdToSkipLetsYouOutWithoutRecording() throws Exception {
        long deck = deckWith("skip", 1);
        enable(deck, 1);
        long before = totalReps(deck);

        unlock();
        assertNotNull(device.wait(Until.findObject(By.text("Show answer")), SHOW_TIMEOUT));
        device.findObject(By.text("Hold to skip")).click();
        assertNotNull("a tap is not enough", device.wait(Until.findObject(By.text("Show answer")), 3_000));
        device.findObject(By.text("Hold to skip")).longClick();
        assertTrue(device.wait(Until.gone(By.text("Show answer")), GONE_TIMEOUT));
        assertEquals(before, totalReps(deck));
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

    @Test public void nothingDueNeverBlocks() throws Exception {
        long deck = deckWith("empty", 0);
        enable(deck, 1);
        unlock();
        assertNull(device.wait(Until.findObject(By.text("Show answer")), 20_000));
    }

    @Test public void turnedOffNeverBlocks() throws Exception {
        long deck = deckWith("off", 1);
        prefs.setDeckId(deck);
        prefs.setEnabled(false);
        unlock();
        assertNull(device.wait(Until.findObject(By.text("Show answer")), 20_000));
    }

    // --- helpers ---

    private void enable(long deck, int cards) throws Exception {
        prefs.setDeckId(deck);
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

    private long basicModel() {
        try (Cursor c = cr.query(Uri.withAppendedPath(BASE, "models"), new String[] {"_id", "name"}, null, null, null)) {
            while (c.moveToNext()) if ("Basic".equals(c.getString(1))) return c.getLong(0);
        }
        throw new AssertionError("No Basic note type in AnkiDroid");
    }

    /** Sum of AnkiDroid's own `reps` counter over all cards in the deck. */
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
        ParcelFileDescriptor pfd = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(cmd);
        try (InputStream in = new FileInputStream(pfd.getFileDescriptor())) {
            byte[] buf = new byte[1024];
            while (in.read(buf) != -1) { }
        }
    }
}
