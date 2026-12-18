package com.atai44.ankigate;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;

/** Talks to AnkiDroid through its public content provider (FlashCardsContract). */
final class Anki {
    static final String PACKAGE = "com.ichi2.anki";
    static final String PERMISSION = PACKAGE + ".permission.READ_WRITE_DATABASE";
    private static final Uri BASE = Uri.parse("content://" + PACKAGE + ".flashcards");
    private static final Uri DECKS = Uri.withAppendedPath(BASE, "decks");
    private static final Uri SCHEDULE = Uri.withAppendedPath(BASE, "schedule");

    static final class Deck {
        final long id;
        final String name;
        /** Learning and review cards AnkiDroid would still show today. */
        final int seen;
        /** New cards AnkiDroid would still introduce today. */
        final int fresh;
        /** The learning cards among {@link #seen}. */
        final int learning;
        Deck(long id, String name, int seen, int fresh) { this(id, name, seen, fresh, 0); }
        Deck(long id, String name, int seen, int fresh, int learning) {
            this.id = id; this.name = name; this.seen = seen; this.fresh = fresh; this.learning = learning;
        }
        /** Cards still to do today, with or without new ones. */
        int due(boolean excludeNew) { return excludeNew ? seen : seen + fresh; }
        @Override public String toString() { return name; }
    }

    static final class Card {
        final long noteId;
        final int ord;
        final int buttons;
        final String[] nextTimes;
        final String question;
        final String answer;
        final String css;
        final long deckId;
        final String deckName;
        /** Review count when fetched; an answer that was really recorded raises it. */
        final long reps;
        /** False for a card taken from further down AnkiDroid's queue (when cards ahead of it are being skipped). */
        final boolean onTop;
        /** What its deck still had to do when it was fetched: {new, learning, review}. */
        int[] counts = new int[3];
        /** Which of those three this card is: 0 new, 1 learning, 2 review. */
        int kind = 2;
        /** The deck it was asked from (the one in the priority list; its own deck may be a subdeck of that). */
        long fromDeck;
        /** The grade given in Anki Jail, 0 while unanswered. */
        int ease;
        /** Cards shown before it whose answers AnkiDroid hadn't been given when {@link #counts} were read. */
        Card[] uncounted = new Card[0];
        boolean same(Card other) { return other != null && other.noteId == noteId && other.ord == ord; }
        Card(long noteId, int ord, int buttons, String[] nextTimes, String question, String answer, String css,
                long deckId, String deckName, long reps) {
            this(noteId, ord, buttons, nextTimes, question, answer, css, deckId, deckName, reps, true);
        }
        Card(long noteId, int ord, int buttons, String[] nextTimes, String question, String answer, String css,
                long deckId, String deckName, long reps, boolean onTop) {
            this.onTop = onTop;
            this.noteId = noteId; this.ord = ord; this.buttons = buttons; this.nextTimes = nextTimes;
            this.question = question; this.answer = answer; this.css = css;
            this.deckId = deckId; this.deckName = deckName; this.reps = reps;
        }
    }

    /** How far down AnkiDroid's queue to look for a card that isn't new. */
    private static final int LOOK_AHEAD = 50;
    private static final int QUEUE_NEW = 0;

    private final Context context;
    private final ContentResolver resolver;

    Anki(Context context) {
        this.context = context;
        this.resolver = context.getContentResolver();
    }

    boolean installed() {
        try {
            context.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    boolean hasPermission() {
        return context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    List<Deck> decks() {
        ArrayList<Deck> decks = new ArrayList<>();
        try (Cursor c = resolver.query(DECKS, new String[] {"deck_id", "deck_name", "deck_count"}, null, null, null)) {
            if (c == null) throw new IllegalStateException("AnkiDroid did not answer");
            while (c.moveToNext()) decks.add(deck(c));
        }
        decks.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return decks;
    }

    /** The next due card from the first deck in priority order that has one, or null. Empty list = AnkiDroid's current deck. */
    Card nextCard(List<Long> priority) { return nextCard(priority, new Card[0]); }

    /** As above, but never one of {@code skip}: cards already shown whose answers AnkiDroid hasn't been given yet. */
    Card nextCard(List<Long> priority, Card... skip) {
        List<Deck> decks = decks();
        boolean excludeNew = new Prefs(context).excludeNew();
        if (priority.isEmpty()) return nextCard(0, decks, excludeNew, skip);
        for (long id : priority) {
            Deck d = find(decks, id);
            // Asking for a deck's cards makes AnkiDroid switch decks for a moment, so skip decks with nothing due.
            if (d == null || d.due(excludeNew) == 0) continue;
            Card c = nextCard(id, decks, excludeNew, skip);
            if (c != null) return c;
        }
        return null;
    }

    Card nextCard(long deckId) { return nextCard(deckId, decks(), new Prefs(context).excludeNew()); }

    /**
     * The next card AnkiDroid would show for this deck, or null if nothing is due. deckId 0 = AnkiDroid's current deck.
     * With excludeNew, the first card in AnkiDroid's queue that isn't new.
     */
    private Card nextCard(long deckId, List<Deck> decks, boolean excludeNew, Card... skip) {
        Deck deck = deckId == 0 ? selected() : find(decks, deckId);
        // Today's new cards may all come first, so look past every one of them (and past the cards to skip).
        int limit = 1 + skip.length + (excludeNew ? (deck == null ? LOOK_AHEAD : deck.fresh) : 0);
        List<Object[]> queue = queue(deckId, limit);
        scan:
        for (int i = 0; i < queue.size(); i++) {
            long noteId = (Long) queue.get(i)[0];
            int ord = (Integer) queue.get(i)[1];
            for (Card s : skip) if (s != null && s.noteId == noteId && s.ord == ord) continue scan;
            String question, answer;
            long cardDeck, reps;
            int kind;
            try (Cursor c = resolver.query(cardUri(noteId, ord), new String[] {"question", "answer", "deck_id", "reps", "queue"}, null, null, null)) {
                if (c == null || !c.moveToFirst()) throw new IllegalStateException("Card not found");
                int q = c.getInt(4);
                if (excludeNew && q == QUEUE_NEW) continue;
                kind = q == QUEUE_NEW ? 0 : q == 2 ? 2 : 1;
                question = c.getString(0);
                answer = c.getString(1);
                cardDeck = c.getLong(2);
                reps = c.getLong(3);
            }
            Deck d = find(decks, cardDeck);
            Card card = new Card(noteId, ord, (Integer) queue.get(i)[2], (String[]) queue.get(i)[3], question, answer, css(noteId),
                    cardDeck, d == null ? "" : d.name, reps, i == 0);
            card.kind = kind;
            card.fromDeck = deck == null ? cardDeck : deck.id;
            card.uncounted = skip;
            if (deck != null) card.counts = new int[] {excludeNew ? 0 : deck.fresh, deck.learning, deck.seen - deck.learning};
            return card;
        }
        return null;
    }

    /** The first cards of the deck's queue, each {noteId, ord, buttons, next review times}. Leaves that queue loaded in AnkiDroid. */
    private List<Object[]> queue(long deckId, int limit) {
        boolean current = deckId == 0 || deckId == selectedDeck();
        String selection = "limit=" + limit + (current ? "" : ",deckID=" + deckId);
        ArrayList<Object[]> out = new ArrayList<>();
        try (Cursor c = resolver.query(SCHEDULE, new String[] {"note_id", "ord", "button_count", "next_review_times"}, selection, null, null)) {
            if (c == null) throw new IllegalStateException("AnkiDroid did not answer");
            while (c.moveToNext()) {
                int buttons = c.getInt(2);
                out.add(new Object[] {c.getLong(0), c.getInt(1), buttons, parseTimes(c.getString(3), buttons)});
            }
        }
        return out;
    }

    /**
     * Makes AnkiDroid drop the queue it has loaded, by having it look at another deck for a
     * moment. With no queue loaded it accepts an answer for any card, not just the top one.
     */
    private void unloadQueue() {
        long selected = selectedDeck();
        for (Deck d : decks()) {
            if (d.id == selected) continue;
            try (Cursor c = resolver.query(SCHEDULE, new String[] {"note_id"}, "limit=1,deckID=" + d.id, null, null)) { /* the query is the point */ }
            return;
        }
        // No other deck listed: AnkiDroid leaves an empty Default deck (id 1) out of its list, but it is still there.
        if (selected != 1) try (Cursor c = resolver.query(SCHEDULE, new String[] {"note_id"}, "limit=1,deckID=1", null, null)) { /* as above */ }
    }

    /** The deck AnkiDroid itself is on, or -1. */
    private long selectedDeck() {
        try (Cursor c = resolver.query(Uri.withAppendedPath(BASE, "selected_deck"), new String[] {"deck_id"}, null, null, null)) {
            return c != null && c.moveToFirst() ? c.getLong(0) : -1;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private long reps(Card card) {
        try (Cursor c = resolver.query(cardUri(card.noteId, card.ord), new String[] {"reps"}, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new IllegalStateException("Card not found");
            return c.getLong(0);
        }
    }

    private static Uri cardUri(long noteId, int ord) {
        return BASE.buildUpon().appendPath("notes").appendPath(Long.toString(noteId))
                .appendPath("cards").appendPath(Integer.toString(ord)).build();
    }

    static Deck find(List<Deck> decks, long id) {
        for (Deck d : decks) if (d.id == id) return d;
        return null;
    }

    /** The note type's styling, so the card looks the way it does in AnkiDroid. */
    private String css(long noteId) {
        try {
            long mid;
            try (Cursor c = resolver.query(Uri.withAppendedPath(BASE, "notes/" + noteId), new String[] {"mid"}, null, null, null)) {
                if (c == null || !c.moveToFirst()) return "";
                mid = c.getLong(0);
            }
            try (Cursor c = resolver.query(Uri.withAppendedPath(BASE, "models/" + mid), new String[] {"css"}, null, null, null)) {
                if (c == null || !c.moveToFirst()) return "";
                String css = c.getString(0);
                return css == null ? "" : css;
            }
        } catch (RuntimeException e) {
            return "";
        }
    }

    /**
     * Records the answer in AnkiDroid exactly as its own reviewer would. ease is 1..buttons.
     *
     * AnkiDroid only accepts an answer for the card on top of the queue it currently has
     * loaded, and reports success even when it refused. So load the card's queue right
     * before answering and check afterwards that the review was really counted.
     */
    void answer(Card card, int ease, long millis) {
        ContentValues v = new ContentValues();
        v.put("note_id", card.noteId);
        v.put("ord", card.ord);
        v.put("answer_ease", ease);
        v.put("time_taken", millis);
        for (int attempt = 0; attempt < 3; attempt++) {
            // Its deck's queue is loaded; if the card isn't the one on top of it, drop the queue instead.
            List<Object[]> top = queue(card.deckId, 1);
            if (top.isEmpty() || (Long) top.get(0)[0] != card.noteId || (Integer) top.get(0)[1] != card.ord) unloadQueue();
            if (resolver.update(SCHEDULE, v, null, null) != 1) throw new IllegalStateException("AnkiDroid did not record the answer");
            if (reps(card) > card.reps) return;
        }
        throw new IllegalStateException("AnkiDroid refused the answer. Open AnkiDroid and try again");
    }

    /** The deck AnkiDroid itself is on, with what's still due in it (including its subdecks). */
    Deck selected() {
        try (Cursor c = resolver.query(Uri.withAppendedPath(BASE, "selected_deck"), new String[] {"deck_id", "deck_name", "deck_count"}, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new IllegalStateException("AnkiDroid did not answer");
            return deck(c);
        }
    }

    /** From a row of deck_id, deck_name, deck_count; the counts are [learning, review, new]. */
    private static Deck deck(Cursor c) {
        int[] counts = new int[3];
        try {
            JSONArray a = new JSONArray(c.getString(2));
            for (int i = 0; i < 3; i++) counts[i] = a.optInt(i, 0);
        } catch (Exception ignored) { }
        return new Deck(c.getLong(0), c.getString(1), counts[0] + counts[1], counts[2], counts[0]);
    }

    /** Cards of this deck (and its subdecks) reviewed so far this Anki day, or -1 if AnkiDroid can't say. */
    int doneToday(Deck deck) {
        String name = deck.name.replace("\\", "\\\\").replace("\"", "\\\"").replace("*", "\\*").replace("_", "\\_");
        try (Cursor c = resolver.query(Uri.withAppendedPath(BASE, "cards"), new String[] {"_id"}, "rated:1 \"deck:" + name + "\"", null, null)) {
            return c == null ? -1 : c.getCount();
        } catch (RuntimeException e) {
            return -1;   // AnkiDroid older than 2.25 has no card search
        }
    }

    /** AnkiDroid's version name, e.g. "2.25.3", or "". */
    String version() {
        try {
            String v = context.getPackageManager().getPackageInfo(PACKAGE, 0).versionName;
            return v == null ? "" : v;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /** True if this AnkiDroid refreshes its own review screen after another app answers a card (2.25+). */
    static boolean refreshesAfterOutsideAnswers(String version) {
        String[] parts = version.split("[^0-9]+");
        try {
            int major = Integer.parseInt(parts[0]), minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return major > 2 || (major == 2 && minor >= 25);
        } catch (RuntimeException e) {
            return true;   // unknown version: don't nag
        }
    }

    static String[] parseTimes(String json, int buttons) {
        String[] out = new String[buttons];
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < buttons; i++) out[i] = a.optString(i, "");
        } catch (Exception e) {
            for (int i = 0; i < buttons; i++) out[i] = "";
        }
        return out;
    }
}
