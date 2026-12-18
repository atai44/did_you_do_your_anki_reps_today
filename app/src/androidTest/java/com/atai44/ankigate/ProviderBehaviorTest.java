package com.atai44.ankigate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import java.util.Arrays;
import java.util.Collections;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Answering through AnkiDroid's provider, against a real AnkiDroid: the cases where it quietly drops answers. */
@RunWith(AndroidJUnit4.class)
public class ProviderBehaviorTest {
    private static final Uri BASE = Uri.parse("content://com.ichi2.anki.flashcards");
    private ContentResolver cr;
    private Context context;
    private Anki anki;

    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        cr = context.getContentResolver();
        anki = new Anki(context);
        UnlockGateTest.automation()
                .executeShellCommand("pm grant com.atai44.ankigate " + Anki.PERMISSION).close();
        Thread.sleep(2000);
    }

    private long deck(String tag, int notes) {
        ContentValues d = new ContentValues();
        d.put("deck_name", "GateTest::" + tag + System.currentTimeMillis());
        long deck = Long.parseLong(cr.insert(Uri.withAppendedPath(BASE, "decks"), d).getLastPathSegment());
        long mid;
        try (Cursor c = cr.query(Uri.withAppendedPath(BASE, "models"), new String[] {"_id", "name"}, null, null, null)) {
            mid = -1;
            while (c.moveToNext()) if ("Basic".equals(c.getString(1))) mid = c.getLong(0);
        }
        ContentValues[] v = new ContentValues[notes];
        for (int i = 0; i < notes; i++) {
            v[i] = new ContentValues();
            v[i].put("mid", mid);
            v[i].put("flds", "Q " + tag + i + "\u001fA");
            v[i].put("tags", "gatetest");
        }
        cr.bulkInsert(Uri.withAppendedPath(BASE, "notes").buildUpon().appendQueryParameter("deckId", Long.toString(deck)).build(), v);
        return deck;
    }

    private long[] top(String selection) {
        try (Cursor c = cr.query(Uri.withAppendedPath(BASE, "schedule"), new String[] {"note_id", "ord"}, selection, null, null)) {
            if (c == null || !c.moveToFirst()) return null;
            return new long[] {c.getLong(0), c.getLong(1)};
        }
    }

    private long reps(long[] card) {
        try (Cursor c = cr.query(Uri.withAppendedPath(BASE, "notes/" + card[0] + "/cards/" + card[1]), new String[] {"reps"}, null, null, null)) {
            c.moveToFirst();
            return c.getLong(0);
        }
    }

    private void select(long deck) {
        ContentValues sel = new ContentValues();
        sel.put("deck_id", deck);
        cr.update(Uri.withAppendedPath(BASE, "selected_deck"), sel, null, null);
    }

    /**
     * AnkiDroid only accepts an answer for the card on top of the queue it has loaded, and
     * says "1 updated" even when it refused. This is what happens when AnkiDroid is open on
     * another deck: its queue gets reloaded between Anki Jail showing a card and answering it.
     */
    @Test public void answerIsRecordedEvenIfAnkiDroidLoadedAnotherDecksQueueMeanwhile() {
        long a = deck("qa", 2), b = deck("qb", 2);
        select(a);
        Anki.Card card = anki.nextCard(Collections.singletonList(b));
        long[] other = top("limit=1");   // AnkiDroid (re)builds its queue for its own selected deck
        assertTrue(other[0] != card.noteId);
        anki.answer(card, 3, 3000);
        assertEquals("answer recorded", 1, reps(new long[] {card.noteId, card.ord}));
    }

    @Test public void answeringStraightAfterFetching() {
        long a = deck("sa", 2), b = deck("sb", 2);
        select(a);
        Anki.Card card = anki.nextCard(Collections.singletonList(b));
        anki.answer(card, 3, 3000);
        assertEquals("answer recorded", 1, reps(new long[] {card.noteId, card.ord}));
        assertEquals("the card names its deck", b, card.deckId);
        assertTrue(card.deckName.startsWith("GateTest::sb"));
    }

    /** An answer AnkiDroid didn't count (here: the card's review count is already past what we expect) must be reported, not silently dropped. */
    @Test public void uncountedAnswerIsReported() {
        long a = deck("ta", 1);
        select(a);
        Anki.Card real = anki.nextCard(Collections.singletonList(a));
        Anki.Card card = new Anki.Card(real.noteId, real.ord, 4, new String[4], "", "", "", a, "", 99);
        try {
            anki.answer(card, 3, 3000);
            fail("should have been reported");
        } catch (IllegalStateException expected) { }
    }

    /**
     * With new cards excluded, the card shown is one from further down AnkiDroid's queue.
     * AnkiDroid must still record its answer, whether or not the deck is the one it has selected.
     */
    @Test public void excludingNewCardsSkipsThemAndStillRecordsTheAnswer() {
        Prefs prefs = new Prefs(context);
        for (boolean selected : new boolean[] {true, false}) {
            long a = deck("xa" + selected, 3), other = deck("xo" + selected, 1);
            select(selected ? a : other);
            prefs.setExcludeNew(true);
            try {
                assertNull("only new cards: nothing to show", anki.nextCard(Collections.singletonList(a)));
                prefs.setExcludeNew(false);
                Anki.Card first = anki.nextCard(Collections.singletonList(a));
                anki.answer(first, 1, 3000);   // "Again": now a learning card, behind the two new ones
                prefs.setExcludeNew(true);
                Anki.Card card = anki.nextCard(Collections.singletonList(a));
                assertNotNull("the learning card is offered", card);
                assertEquals(first.noteId, card.noteId);
                assertFalse("it isn't the top of AnkiDroid's queue", card.onTop);
                anki.answer(card, 3, 3000);
                assertEquals("answer recorded (deck selected in AnkiDroid: " + selected + ")", 2, reps(new long[] {card.noteId, card.ord}));
                new Prefs(context).setDecks(Collections.singletonList(a));
                assertEquals("progress leaves new cards out", 0, Progress.load(context).remaining() - Progress.load(context).remaining.get(0));
            } finally {
                prefs.setExcludeNew(false);
            }
        }
    }

    /**
     * Undo holds an answer back while the next card is already showing. So the card after
     * next must be fetchable without the held ones, and answers must be accepted in either order.
     */
    @Test public void cardsCanBeFetchedAheadAndAnsweredLater() {
        for (boolean selected : new boolean[] {true, false}) {
            long a = deck("ua" + selected, 3), other = deck("uo" + selected, 1);
            select(selected ? a : other);
            java.util.List<Long> decks = Collections.singletonList(a);
            long t0 = System.currentTimeMillis();
            Anki.Card first = anki.nextCard(decks);
            long t1 = System.currentTimeMillis();
            Anki.Card second = anki.nextCard(decks, first);
            Anki.Card third = anki.nextCard(decks, second, first);
            assertNotNull(second);
            assertNotNull(third);
            assertFalse(first.same(second));
            assertFalse(third.same(first) || third.same(second));
            assertNull("nothing beyond the three", anki.nextCard(decks, first, second, third));
            long t2 = System.currentTimeMillis();
            anki.answer(first, 3, 3000);
            long t3 = System.currentTimeMillis();
            anki.answer(third, 3, 3000);   // not the top of the queue
            anki.answer(second, 3, 3000);
            assertEquals(1, reps(new long[] {first.noteId, first.ord}));
            assertEquals(1, reps(new long[] {second.noteId, second.ord}));
            assertEquals(1, reps(new long[] {third.noteId, third.ord}));
            android.util.Log.i("AnkiJailTiming", "selected=" + selected + " nextCard=" + (t1 - t0) + "ms answer=" + (t3 - t2) + "ms");
            t0 = System.currentTimeMillis();
            anki.decks();
            android.util.Log.i("AnkiJailTiming", "decks=" + (System.currentTimeMillis() - t0) + "ms");
        }
    }

    @Test public void progressCountsWhatIsLeftAndDonePerDeck() {
        long a = deck("pa", 3), b = deck("pb", 1);
        new Prefs(context).setDecks(Arrays.asList(a, b));
        Progress before = Progress.load(context);
        assertEquals(Arrays.asList(3, 1), before.remaining);
        assertEquals(Arrays.asList(0, 0), before.done);
        anki.answer(anki.nextCard(Collections.singletonList(a)), 4, 3000);
        Progress after = Progress.load(context);
        assertEquals(Arrays.asList(2, 1), after.remaining);
        assertEquals(Arrays.asList(1, 0), after.done);
        assertTrue(after.title(context), after.title(context).startsWith("3 left"));
    }
}
