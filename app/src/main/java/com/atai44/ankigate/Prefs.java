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

    /** Whether to show pictures and play audio from AnkiDroid's media folder (when it can be read). */
    boolean media() { return p.getBoolean("media", true); }
    void setMedia(boolean on) { p.edit().putBoolean("media", on).apply(); }

    /** Minutes between reminder notifications; 0 = no reminders. */
    int remindMinutes() { return p.getInt("remind_minutes", 0); }
    void setRemindMinutes(int n) { p.edit().putInt("remind_minutes", n).apply(); }

    int remindCards() { return p.getInt("remind_cards", 1); }
    void setRemindCards(int n) { p.edit().putInt("remind_cards", n).apply(); }

    /** An app or website that costs reviews to use. */
    static final class Target {
        static final int EVERY_TAP = 0, UNTIL_DONE = -1;
        final boolean site;
        /** Package name, or the site's domain. */
        final String id;
        final String label;
        /** Minutes between reviews, or EVERY_TAP, or UNTIL_DONE. */
        final int mode;
        /** Cards per review (not used by UNTIL_DONE). */
        final int cards;
        Target(boolean site, String id, String label, int mode, int cards) {
            this.site = site; this.id = id; this.label = label; this.mode = mode; this.cards = Math.max(1, cards);
        }

        String modeLabel() {
            if (mode == UNTIL_DONE) return "until reviews are done";
            return cards + (cards == 1 ? " card " : " cards ") + (mode == EVERY_TAP ? "every tap" : "every " + mode + " min");
        }
    }

    List<Target> targets() {
        ArrayList<Target> out = new ArrayList<>();
        for (String line : p.getString("targets", "").split("\n")) {
            String[] f = line.split("\t");
            if (f.length < 4) continue;
            try {
                out.add(new Target(f[0].equals("site"), f[1], f[2], Integer.parseInt(f[3]), f.length > 4 ? Integer.parseInt(f[4]) : 1));
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    void setTargets(List<Target> targets) {
        StringBuilder raw = new StringBuilder();
        for (Target t : targets) {
            raw.append(t.site ? "site" : "app").append('\t').append(t.id).append('\t')
                    .append(t.label.replace('\t', ' ').replace('\n', ' ')).append('\t').append(t.mode).append('\t').append(t.cards).append('\n');
        }
        p.edit().putString("targets", raw.toString()).apply();
    }
}
