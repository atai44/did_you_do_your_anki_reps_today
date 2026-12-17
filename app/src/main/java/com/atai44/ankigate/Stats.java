package com.atai44.ankigate;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Counters Anki Jail keeps for itself: cards answered through it (by trigger), how long it
 * has been switched on, and when each day's reviews were finished. Kept in their own
 * preferences file so they survive restarts and app updates.
 */
final class Stats {
    /** Anki's default "next day starts at" hour; AnkiDroid doesn't share the real setting. */
    static final int DAY_START_HOUR = 4;
    private static final long DAY_MS = 24 * 60 * 60 * 1000L;
    private static final int KEEP_DAYS = 3650;

    private final SharedPreferences p;

    Stats(Context context) { p = context.getSharedPreferences("stats", Context.MODE_PRIVATE); }

    // ---- cards answered through Anki Jail ----

    void recordAnswer(Trigger trigger, long millisTaken) { recordAnswer(trigger, millisTaken, System.currentTimeMillis()); }

    void recordAnswer(Trigger trigger, long millisTaken, long now) {
        TreeMap<String, int[]> daily = daily();
        // Cards answered before days were kept apart: remembered so the running total still starts from them.
        if (daily.isEmpty() && !p.contains("before_daily")) p.edit().putLong("before_daily", answered()).apply();
        int[] today = daily.get(dayKey(now));
        if (today == null) daily.put(dayKey(now), today = new int[Trigger.values().length]);
        today[trigger.ordinal()]++;
        StringBuilder raw = new StringBuilder();
        for (Map.Entry<String, int[]> e : daily.entrySet()) {
            raw.append(e.getKey()).append('=');
            for (Trigger t : Trigger.values()) if (e.getValue()[t.ordinal()] > 0) raw.append(t.name()).append(':').append(e.getValue()[t.ordinal()]).append(',');
            raw.append(';');
        }
        p.edit().putString("daily", raw.toString()).apply();
        p.edit()
                .putLong("answered", answered() + 1)
                .putLong("answered_" + trigger.name(), answered(trigger) + 1)
                .putLong("answer_ms", p.getLong("answer_ms", 0) + millisTaken)
                .apply();
    }

    /** Anki day (yyyy-MM-dd) -> cards answered that day, one count per {@link Trigger} in its order. */
    TreeMap<String, int[]> daily() {
        TreeMap<String, int[]> out = new TreeMap<>();
        for (String part : p.getString("daily", "").split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            int[] counts = new int[Trigger.values().length];
            for (String one : part.substring(eq + 1).split(",")) {
                int colon = one.indexOf(':');
                if (colon <= 0) continue;
                try { counts[Trigger.valueOf(one.substring(0, colon)).ordinal()] = Integer.parseInt(one.substring(colon + 1)); }
                catch (IllegalArgumentException ignored) { }
            }
            out.put(part.substring(0, eq), counts);
        }
        return out;
    }

    /** Cards answered before per-day counts were kept. */
    long beforeDaily() { return p.getLong("before_daily", p.getString("daily", "").isEmpty() ? answered() : 0); }

    long answered() { return p.getLong("answered", 0); }
    long answered(Trigger trigger) { return p.getLong("answered_" + trigger.name(), 0); }

    /** Average seconds per card measured in Anki Jail, used to estimate the time left. */
    double secondsPerCard() {
        long n = answered();
        return n < 5 ? 10 : Math.max(2, p.getLong("answer_ms", 0) / 1000.0 / n);
    }

    // ---- how long Anki Jail has been switched on ----

    /**
     * Call when switched on and whenever the service starts (boot, app update, restart).
     * {@code bootedAt} is when the phone last started: a stretch left open from before that
     * is counted only up to when we last ran, so time the phone was off isn't included.
     */
    void activeStart(long now, long bootedAt) {
        long since = p.getLong("active_since", 0);
        long alive = p.getLong("active_alive", since);
        SharedPreferences.Editor e = p.edit();
        if (since != 0 && alive >= bootedAt && alive <= now) {
            e.putLong("active_alive", now).apply();   // still the same stretch
            return;
        }
        if (since != 0) e.putLong("active_total", p.getLong("active_total", 0) + Math.max(0, alive - since));
        e.putLong("active_since", now).putLong("active_alive", now).apply();
    }

    /** Call now and then while on, so an unexpected power-off loses little. */
    void activeAlive(long now) {
        if (p.getLong("active_since", 0) != 0) p.edit().putLong("active_alive", now).apply();
    }

    /** Call when switched off or the phone shuts down. */
    void activeStop(long now) {
        long since = p.getLong("active_since", 0);
        if (since == 0) return;
        p.edit().putLong("active_total", p.getLong("active_total", 0) + Math.max(0, now - since))
                .remove("active_since").remove("active_alive").apply();
    }

    long activeMillis(long now) {
        long since = p.getLong("active_since", 0);
        return p.getLong("active_total", 0) + (since == 0 ? 0 : Math.max(0, now - since));
    }

    // ---- when each day's reviews were finished ----

    /**
     * Call whenever the number of cards still due is known. Records the moment it first
     * reaches zero on a day that had cards due earlier. Returns true if this call recorded it.
     */
    boolean noteRemaining(int remaining, long now) {
        String day = dayKey(now);
        if (remaining > 0) {
            if (!day.equals(p.getString("due_seen_day", ""))) p.edit().putString("due_seen_day", day).apply();
            return false;
        }
        if (!day.equals(p.getString("due_seen_day", ""))) return false;
        TreeMap<String, Long> done = completions();
        if (done.containsKey(day)) return false;
        done.put(day, now);
        while (done.size() > KEEP_DAYS) done.remove(done.firstKey());
        StringBuilder raw = new StringBuilder();
        for (Map.Entry<String, Long> e : done.entrySet()) raw.append(e.getKey()).append('=').append(e.getValue()).append(';');
        p.edit().putString("completions", raw.toString()).apply();
        return true;
    }

    /** Anki day (yyyy-MM-dd) -> when that day's reviews were finished. */
    TreeMap<String, Long> completions() {
        TreeMap<String, Long> out = new TreeMap<>();
        for (String part : p.getString("completions", "").split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) out.put(part.substring(0, eq), Long.parseLong(part.substring(eq + 1)));
        }
        return out;
    }

    /** When today's reviews were finished, or 0. */
    long completedToday(long now) {
        Long t = completions().get(dayKey(now));
        return t == null ? 0 : t;
    }

    /** Average finishing time over the last {@code days} recorded days, as millis after the Anki day started; -1 if none. */
    long averageCompletionOffset(int days) {
        List<Long> times = new ArrayList<>(completions().values());
        if (times.isEmpty()) return -1;
        long sum = 0;
        int n = 0;
        for (int i = times.size() - 1; i >= 0 && n < days; i--, n++) sum += times.get(i) - dayStart(times.get(i));
        return sum / n;
    }

    // ---- why it was turned off ----

    /** Records that Anki Jail was turned off or an app or website rule was removed, with the reason the user typed. */
    void recordTurnOff(long now, String reason) {
        String line = now + "\t" + reason.replace('\t', ' ').replace('\n', ' ').trim() + "\n";
        p.edit().putString("turn_offs", p.getString("turn_offs", "") + line).apply();
    }

    /** Every such entry, oldest first: {when (millis as text), what and why}. */
    List<String[]> turnOffs() {
        List<String[]> out = new ArrayList<>();
        for (String line : p.getString("turn_offs", "").split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0) out.add(new String[] {line.substring(0, tab), line.substring(tab + 1)});
        }
        return out;
    }

    // ---- the Anki day ----

    /** Start of the Anki day containing {@code now} (04:00 local time). */
    static long dayStart(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        if (c.get(Calendar.HOUR_OF_DAY) < DAY_START_HOUR) c.add(Calendar.DAY_OF_MONTH, -1);
        c.set(Calendar.HOUR_OF_DAY, DAY_START_HOUR);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** How far through the Anki day {@code now} is, 0..1. */
    static double dayFraction(long now) {
        return Math.min(1, Math.max(0, (now - dayStart(now)) / (double) DAY_MS));
    }

    static String dayKey(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(dayStart(now));
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** The Anki day {@code back} days before the one containing {@code now}. */
    static String dayKey(long now, int back) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(dayStart(now));
        c.add(Calendar.DAY_OF_MONTH, -back);
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** "3 days 4 hours 1 minute 9 seconds", counting up by the second; units before the first that isn't zero are left out. */
    static String clock(long millis) {
        long s = millis / 1000;
        long[] amounts = {s / 86400, (s / 3600) % 24, (s / 60) % 60, s % 60};
        String[] units = {"day", "hour", "minute", "second"};
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (out.length() == 0 && amounts[i] == 0 && i < 3) continue;
            if (out.length() > 0) out.append(' ');
            out.append(amounts[i]).append(' ').append(units[i]).append(amounts[i] == 1 ? "" : "s");
        }
        return out.toString();
    }

    /** "3d 4h", "5h 12m", "8m". */
    static String duration(long millis) {
        long minutes = millis / 60_000;
        long d = minutes / (24 * 60), h = (minutes / 60) % 24, m = minutes % 60;
        if (d > 0) return d + "d " + h + "h";
        if (h > 0) return h + "h " + m + "m";
        return m + "m";
    }
}
