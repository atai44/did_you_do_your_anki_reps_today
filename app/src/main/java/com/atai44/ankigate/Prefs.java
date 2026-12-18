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

    static final int SYSTEM = 0, LIGHT = 1, DARK = 2;
    /** SYSTEM (follow the phone), LIGHT or DARK. */
    int theme() { return p.getInt("theme", SYSTEM); }
    void setTheme(int theme) { p.edit().putInt("theme", theme).apply(); }

    /** Whether Anki Jail should look dark right now. */
    static boolean night(Context context) {
        int theme = new Prefs(context).theme();
        if (theme != SYSTEM) return theme == DARK;
        return (context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    /** The highlight color (switches, charts) the user chose, or 0 for the usual one. */
    int highlight() { return p.getInt("highlight", 0); }
    void setHighlight(int color) { p.edit().putInt("highlight", color).apply(); }
    static int highlight(Context context) {
        int chosen = new Prefs(context).highlight();
        return chosen != 0 ? chosen : context.getColor(R.color.accent);
    }

    /** Mirrors AnkiDroid's "Show button time"; AnkiDroid doesn't share that setting with other apps. */
    boolean showIntervals() { return p.getBoolean("intervals", true); }
    void setShowIntervals(boolean on) { p.edit().putBoolean("intervals", on).apply(); }

    /** Which of Again, Hard, Good, Easy are offered; all four unless the user chose fewer. */
    boolean[] answerButtons() {
        String raw = p.getString("answer_buttons", "1111");
        boolean[] on = new boolean[4];
        for (int i = 0; i < 4; i++) on[i] = raw.length() != 4 || raw.charAt(i) == '1';
        return on;
    }
    void setAnswerButtons(boolean[] on) {
        StringBuilder raw = new StringBuilder();
        for (boolean b : on) raw.append(b ? '1' : '0');
        p.edit().putString("answer_buttons", raw.toString()).apply();
    }

    int cardsPerUnlock() { return p.getInt("cards", 1); }
    void setCardsPerUnlock(int n) { p.edit().putInt("cards", n).apply(); }

    /** Leave new cards for AnkiDroid: only show cards that are being learned or are due for review. */
    boolean excludeNew() { return p.getBoolean("exclude_new", false); }
    void setExcludeNew(boolean on) { p.edit().putBoolean("exclude_new", on).apply(); }

    /** The colour chosen for a deck in the progress bar, or 0 if none was chosen. */
    int deckColor(long deckId) { return p.getInt("color_" + deckId, 0); }
    void setDeckColor(long deckId, int color) { p.edit().putInt("color_" + deckId, color).apply(); }

    /** Whether to show pictures and play audio from AnkiDroid's media folder (when it can be read). */
    boolean media() { return p.getBoolean("media", true); }
    void setMedia(boolean on) { p.edit().putBoolean("media", on).apply(); }

    /** Minutes between reminder notifications; 0 = no reminders. */
    int remindMinutes() { return p.getInt("remind_minutes", 0); }
    void setRemindMinutes(int n) { p.edit().putInt("remind_minutes", n).apply(); }

    int widgetCards() { return p.getInt("widget_cards", 1); }
    void setWidgetCards(int n) { p.edit().putInt("widget_cards", n).apply(); }
    int remindCards() { return p.getInt("remind_cards", 1); }
    void setRemindCards(int n) { p.edit().putInt("remind_cards", n).apply(); }

    /** An app or website that costs reviews to use. */
    static final class Target {
        static final int EVERY_TAP = 0, UNTIL_DONE = -1;
        final boolean site;
        /** Package name, or the site's domain. */
        final String id;
        final String label;
        /** Minutes between reviews (may be a fraction), or EVERY_TAP, or UNTIL_DONE. */
        final double mode;
        /** Cards per review (not used by UNTIL_DONE). */
        final int cards;
        Target(boolean site, String id, String label, double mode, int cards) {
            this.site = site; this.id = id; this.label = label; this.mode = mode; this.cards = Math.max(1, cards);
        }

        String modeLabel() {
            if (mode == UNTIL_DONE) return "until reviews are done";
            return cards + (cards == 1 ? " card " : " cards ") + (mode == EVERY_TAP ? "every tap" : "every " + minutes(mode) + " min");
        }

        /** "15", "0.5": no trailing zeros. */
        static String minutes(double m) {
            return m == Math.rint(m) ? Long.toString((long) m) : Double.toString(Math.round(m * 100) / 100.0);
        }
    }

    List<Target> targets() {
        ArrayList<Target> out = new ArrayList<>();
        for (String line : p.getString("targets", "").split("\n")) {
            String[] f = line.split("\t");
            if (f.length < 4) continue;
            try {
                out.add(new Target(f[0].equals("site"), f[1], f[2], Double.parseDouble(f[3]), f.length > 4 ? Integer.parseInt(f[4]) : 1));
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    void setTargets(List<Target> targets) {
        StringBuilder raw = new StringBuilder();
        for (Target t : targets) {
            raw.append(t.site ? "site" : "app").append('\t').append(t.id).append('\t')
                    .append(t.label.replace('\t', ' ').replace('\n', ' ')).append('\t').append(Target.minutes(t.mode)).append('\t').append(t.cards).append('\n');
        }
        p.edit().putString("targets", raw.toString()).apply();
    }
}
