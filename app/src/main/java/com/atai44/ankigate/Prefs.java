package com.atai44.ankigate;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** The few settings the app keeps. Review history lives in AnkiDroid. */
final class Prefs {
    private final SharedPreferences p;

    Prefs(Context context) { p = context.getSharedPreferences("gate", Context.MODE_PRIVATE); }

    boolean enabled() { return p.getBoolean("enabled", false); }
    void setEnabled(boolean on) { p.edit().putBoolean("enabled", on).apply(); }

    /** Decks in priority order: each unlock takes a card from the first one with something due. Empty = AnkiDroid's current deck. */
    List<Long> decks() {
        ArrayList<Long> ids = new ArrayList<>();
        String raw = p.getString("decks", null);
        if (raw == null) {   // settings from 0.4.0 held a single deck
            long old = p.getLong("deck", 0);
            if (old != 0) ids.add(old);
            return ids;
        }
        for (String id : raw.split(",")) if (!id.isEmpty()) ids.add(Long.parseLong(id));
        return ids;
    }

    void setDecks(List<Long> ids) {
        StringBuilder raw = new StringBuilder();
        for (long id : ids) {
            if (raw.length() > 0) raw.append(',');
            raw.append(id);
        }
        p.edit().putString("decks", raw.toString()).apply();
    }

    /** Mirrors AnkiDroid's "Show button time"; AnkiDroid doesn't share that setting with other apps. */
    boolean showIntervals() { return p.getBoolean("intervals", true); }
    void setShowIntervals(boolean on) { p.edit().putBoolean("intervals", on).apply(); }

    int cardsPerUnlock() { return p.getInt("cards", 1); }
    void setCardsPerUnlock(int n) { p.edit().putInt("cards", n).apply(); }
}
