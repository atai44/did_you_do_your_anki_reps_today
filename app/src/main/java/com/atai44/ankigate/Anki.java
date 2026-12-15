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
        Deck(long id, String name) { this.id = id; this.name = name; }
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
        Card(long noteId, int ord, int buttons, String[] nextTimes, String question, String answer, String css) {
            this.noteId = noteId; this.ord = ord; this.buttons = buttons; this.nextTimes = nextTimes;
            this.question = question; this.answer = answer; this.css = css;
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
        try (Cursor c = resolver.query(DECKS, new String[] {"deck_id", "deck_name"}, null, null, null)) {
            if (c == null) throw new IllegalStateException("AnkiDroid did not answer");
            while (c.moveToNext()) decks.add(new Deck(c.getLong(0), c.getString(1)));
        }
        decks.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return decks;
    }

    /** The next due card from the first deck in priority order that has one, or null. Empty list = AnkiDroid's current deck. */
    Card nextCard(List<Long> priority) {
        if (priority.isEmpty()) return nextCard(0);
        for (long deck : priority) {
            Card c = nextCard(deck);
            if (c != null) return c;
        }
        return null;
    }

    /** The next card AnkiDroid would show for this deck, or null if nothing is due. deckId 0 = AnkiDroid's current deck. */
    Card nextCard(long deckId) {
        String selection = deckId == 0 ? "limit=1" : "limit=1,deckID=" + deckId;
        long noteId;
        int ord, buttons;
        String[] times;
        try (Cursor c = resolver.query(SCHEDULE, new String[] {"note_id", "ord", "button_count", "next_review_times"}, selection, null, null)) {
            if (c == null) throw new IllegalStateException("AnkiDroid did not answer");
            if (!c.moveToFirst()) return null;
            noteId = c.getLong(0);
            ord = c.getInt(1);
            buttons = c.getInt(2);
            times = parseTimes(c.getString(3), buttons);
        }
        String question, answer;
        Uri card = BASE.buildUpon().appendPath("notes").appendPath(Long.toString(noteId))
                .appendPath("cards").appendPath(Integer.toString(ord)).build();
        try (Cursor c = resolver.query(card, new String[] {"question", "answer"}, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new IllegalStateException("Card not found");
            question = c.getString(0);
            answer = c.getString(1);
        }
        return new Card(noteId, ord, buttons, times, question, answer, css(noteId));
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

    /** Records the answer in AnkiDroid exactly as its own reviewer would. ease is 1..buttons. */
    void answer(Card card, int ease, long millis) {
        ContentValues v = new ContentValues();
        v.put("note_id", card.noteId);
        v.put("ord", card.ord);
        v.put("answer_ease", ease);
        v.put("time_taken", millis);
        if (resolver.update(SCHEDULE, v, null, null) != 1) throw new IllegalStateException("AnkiDroid did not record the answer");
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
