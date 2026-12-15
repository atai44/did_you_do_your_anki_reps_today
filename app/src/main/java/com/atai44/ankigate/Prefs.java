package com.atai44.ankigate;

import android.content.Context;
import android.content.SharedPreferences;

/** The few settings the app keeps. Review history lives in AnkiDroid. */
final class Prefs {
    private final SharedPreferences p;

    Prefs(Context context) { p = context.getSharedPreferences("gate", Context.MODE_PRIVATE); }

    boolean enabled() { return p.getBoolean("enabled", false); }
    void setEnabled(boolean on) { p.edit().putBoolean("enabled", on).apply(); }

    /** 0 means "whatever deck is selected in AnkiDroid". */
    long deckId() { return p.getLong("deck", 0); }
    void setDeckId(long id) { p.edit().putLong("deck", id).apply(); }

    int cardsPerUnlock() { return p.getInt("cards", 1); }
    void setCardsPerUnlock(int n) { p.edit().putInt("cards", n).apply(); }
}
