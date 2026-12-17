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
        /** Cards AnkiDroid would still show today: learning + review + new. */
        final int due;
        Deck(long id, String name, int due) { this.id = id; this.name = name; this.due = due; }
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
        Card(long noteId, int ord, int buttons, String[] nextTimes, String question, String answer, String css,
                long deckId, String deckName, long reps) {
            this.noteId = noteId; this.ord = ord; this.buttons = buttons; this.nextTimes = nextTimes;
            this.question = question; this.answer = answer; this.css = css;
            this.deckId = deckId; this.deckName = deckName; this.reps = reps;
        }
    }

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
            while (c.moveToNext()) decks.add(new Deck(c.getLong(0), c.getString(1), sum(c.getString(2))));
        }
        decks.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return decks;
    }

    /** The next due card from the first deck in priority order that has one, or null. Empty list = AnkiDroid's current deck. */
    Card nextCard(List<Long> priority) {
        List<Deck> decks = decks();
        if (priority.isEmpty()) return nextCard(0, decks);
        for (long id : priority) {
            Deck d = find(decks, id);
            // Asking for a deck's cards makes AnkiDroid switch decks for a moment, so skip decks with nothing due.
            if (d == null || d.due == 0) continue;
            Card c = nextCard(id, decks);
            if (c != null) return c;
        }
        return null;
    }

    Card nextCard(long deckId) { return nextCard(deckId, decks()); }

    /** The next card AnkiDroid would show for this deck, or null if nothing is due. deckId 0 = AnkiDroid's current deck. */
    private Card nextCard(long deckId, List<Deck> decks) {
        long[] top = top(deckId);
        if (top == null) return null;
        long noteId = top[0];
        int ord = (int) top[1];
        String question, answer;
        long cardDeck, reps;
        try (Cursor c = resolver.query(cardUri(noteId, ord), new String[] {"question", "answer", "deck_id", "reps"}, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new IllegalStateException("Card not found");
            question = c.getString(0);
            answer = c.getString(1);
            cardDeck = c.getLong(2);
            reps = c.getLong(3);
        }
        Deck d = find(decks, cardDeck);
        return new Card(noteId, ord, (int) top[2], lastTimes, question, answer, css(noteId), cardDeck, d == null ? "" : d.name, reps);
    }

    private String[] lastTimes = new String[0];

    /** {noteId, ord, buttons} of the card on top of the deck's queue, or null. Leaves that queue loaded in AnkiDroid. */
    private long[] top(long deckId) {
        boolean current = deckId == 0 || deckId == selectedDeck();
        String selection = current ? "limit=1" : "limit=1,deckID=" + deckId;
        try (Cursor c = resolver.query(SCHEDULE, new String[] {"note_id", "ord", "button_count", "next_review_times"}, selection, null, null)) {
            if (c == null) throw new IllegalStateException("AnkiDroid did not answer");
            if (!c.moveToFirst()) return null;
            int buttons = c.getInt(2);
            lastTimes = parseTimes(c.getString(3), buttons);
            return new long[] {c.getLong(0), c.getInt(1), buttons};
        }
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
            top(card.deckId);
            if (resolver.update(SCHEDULE, v, null, null) != 1) throw new IllegalStateException("AnkiDroid did not record the answer");
            if (reps(card) > card.reps) return;
        }
        throw new IllegalStateException("AnkiDroid refused the answer. Open AnkiDroid and try again");
    }

    /** The deck AnkiDroid itself is on, with what's still due in it (including its subdecks). */
    Deck selected() {
        try (Cursor c = resolver.query(Uri.withAppendedPath(BASE, "selected_deck"), new String[] {"deck_id", "deck_name", "deck_count"}, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new IllegalStateException("AnkiDroid did not answer");
            return new Deck(c.getLong(0), c.getString(1), sum(c.getString(2)));
        }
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

    private static int sum(String countsJson) {
        try {
            JSONArray a = new JSONArray(countsJson);
            int total = 0;
            for (int i = 0; i < a.length(); i++) total += a.optInt(i, 0);
            return total;
        } catch (Exception e) {
            return 0;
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
