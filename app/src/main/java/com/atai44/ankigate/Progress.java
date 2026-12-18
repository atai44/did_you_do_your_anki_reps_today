package com.atai44.ankigate;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Path.Direction;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.RemoteViews;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Today's reviews, deck by deck: what's left, what's done, and how that is shown in the notification and the widget. */
final class Progress {
    /** One colour per deck, in the order the decks are listed. No reds: the widget's background turns red. */
    static final int[] COLORS = {0xFF1E88E5, 0xFFF9A825, 0xFF8E24AA, 0xFF00897B, 0xFF3949AB, 0xFF6D4C41, 0xFF43A047, 0xFF00ACC1, 0xFF757575, 0xFF212121};
    /** Being this far behind (as a share of the day's reviews) makes the widget fully red. */
    private static final double FULLY_BEHIND = 0.5;
    private static final int ON_PACE = 0xFFFFFFFF, ON_PACE_DARK = 0xFF3C4043, BEHIND = 0xFFE53935, BEHIND_DARK = 0xFFC62828;
    /** By this long after the Anki day starts, everything is expected to be done. */
    private static final long EXPECTED_DAY_MS = 20 * 60 * 60 * 1000L;
    private static final ExecutorService io = Executors.newSingleThreadExecutor();

    final List<String> names = new ArrayList<>();
    final List<Integer> remaining = new ArrayList<>();
    /** Per deck; -1 where AnkiDroid can't say. */
    final List<Integer> done = new ArrayList<>();
    /** Per deck: the colour chosen for it, or 0 to use the one for its place in the list. */
    final List<Integer> colors = new ArrayList<>();

    int color(int i) {
        return i < colors.size() && colors.get(i) != 0 ? colors.get(i) : COLORS[i % COLORS.length];
    }
    double secondsPerCard = 10;
    long finishedAt;

    int remaining() { int n = 0; for (int r : remaining) n += r; return n; }

    /** Total reviewed today, or -1 if unknown. */
    int done() {
        int n = 0;
        for (int d : done) { if (d < 0) return -1; n += d; }
        return n;
    }

    /** Reads the current numbers from AnkiDroid. Slow: not for the main thread. Null if AnkiDroid can't be reached. */
    static Progress load(Context context) {
        Anki anki = new Anki(context);
        if (!anki.installed() || !anki.hasPermission()) return null;
        try {
            Progress p = new Progress();
            Prefs prefs = new Prefs(context);
            List<Long> order = prefs.decks();
            boolean excludeNew = prefs.excludeNew();
            List<Anki.Deck> decks = new ArrayList<>();
            if (order.isEmpty()) {
                decks.add(anki.selected());
            } else {
                List<Anki.Deck> all = anki.decks();
                for (long id : order) { Anki.Deck d = Anki.find(all, id); if (d != null) decks.add(d); }
            }
            for (Anki.Deck d : decks) {
                p.names.add(d.name.substring(d.name.lastIndexOf("::") + 1).replace(":", ""));
                // An answer held back for Undo isn't in AnkiDroid's numbers yet, but it is done.
                int heldHere = ReviewOverlay.held == d.id && d.due(excludeNew) > 0 ? 1 : 0;
                int did = anki.doneToday(d);
                p.remaining.add(d.due(excludeNew) - heldHere);
                p.colors.add(prefs.deckColor(d.id));
                p.done.add(did < 0 ? did : did + heldHere);
            }
            Stats stats = new Stats(context);
            long now = System.currentTimeMillis();
            stats.noteRemaining(p.remaining(), now);
            p.secondsPerCard = stats.secondsPerCard();
            p.finishedAt = stats.completedToday(now);
            return p;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * How far behind today's reviews are, 0 (on pace, ahead, or unknown) to 1: the share of
     * the day's cards that should be done by now but isn't, with FULLY_BEHIND counting as 1.
     */
    double behind(long now) {
        int left = remaining(), did = done();
        if (left == 0 || did < 0) return 0;
        return behind(did / (double) (did + left), (now - Stats.dayStart(now)) / (double) EXPECTED_DAY_MS);
    }

    static double behind(double doneFraction, double dayFraction) {
        double expected = Math.min(1, dayFraction);
        return Math.min(1, Math.max(0, (expected - doneFraction) / FULLY_BEHIND));
    }

    /** The widget's background: white (grey when the phone is in dark mode) when on pace, shading to red the further behind. */
    static int background(double behind, boolean dark) {
        int start = dark ? ON_PACE_DARK : ON_PACE, end = dark ? BEHIND_DARK : BEHIND;
        int out = 0xFF000000;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int from = (start >> shift) & 0xFF, to = (end >> shift) & 0xFF;
            out |= (int) Math.round(from + (to - from) * behind) << shift;
        }
        return out;
    }

    String title(Context context) {
        int left = remaining();
        if (left == 0) {
            if (finishedAt == 0) return "No reviews left";
            // AnkiDroid tells us which cards were reviewed today, not how many times each: so this is cards.
            int cards = done();
            String what = cards < 0 ? "All" : cards == 1 ? "1 card" : cards + " cards";
            return what + " completed at " + DateFormat.getTimeFormat(context).format(new Date(finishedAt));
        }
        return left + " left  ·  ~" + eta(Math.round(left * secondsPerCard));
    }

    static String eta(long seconds) {
        long minutes = Math.max(1, Math.round(seconds / 60.0));
        return minutes < 60 ? minutes + " min" : minutes / 60 + " h " + minutes % 60 + " min";
    }

    /** "● Deck   ● Other", each dot in its deck's colour. */
    CharSequence legend() {
        SpannableStringBuilder out = new SpannableStringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (out.length() > 0) out.append("   ");
            int at = out.length();
            out.append("●");
            out.setSpan(new ForegroundColorSpan(color(i)), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.append(' ').append(names.get(i));
        }
        return out;
    }

    /** How much of the bar each deck still takes up: its cards left as a fraction of all of today's cards, done or not. */
    float[] segments() {
        int n = names.size();
        float total = 0;
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            out[i] = remaining.get(i);
            total += out[i] + Math.max(0, done.get(i));
        }
        for (int i = 0; i < n; i++) out[i] = total == 0 ? 0 : out[i] / total;
        return out;
    }

    /** The bar: full at the start of the day, one colour per deck, and whittled down from the right as cards get done. */
    Bitmap bar(int width, int height, int track) {
        Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Path round = new Path();
        round.addRoundRect(0, 0, width, height, height / 2f, height / 2f, Direction.CW);
        c.clipPath(round);
        c.drawColor(track);
        Paint paint = new Paint();
        float[] seg = segments();
        float x = 0;
        for (int i = 0; i < seg.length; i++) {
            paint.setColor(color(i));
            float w = seg[i] * width;
            c.drawRect(x, 0, x + w, height, paint);
            x += w;
        }
        return b;
    }

    /** The square widget's picture: what's left of each deck stacked from the bottom, the first deck lowest, emptying from the top. */
    Bitmap square(int size, int empty) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Path round = new Path();
        round.addRoundRect(0, 0, size, size, size * 0.24f, size * 0.24f, Direction.CW);
        c.clipPath(round);
        c.drawColor(empty);
        Paint paint = new Paint();
        float[] seg = segments();
        float y = size;
        for (int i = 0; i < seg.length; i++) {
            paint.setColor(color(i));
            float h = seg[i] * size;
            c.drawRect(0, y - h, size, y, paint);
            y -= h;
        }
        return b;
    }

    RemoteViews views(Context context, int layout, int track, boolean legend) {
        RemoteViews v = new RemoteViews(context.getPackageName(), layout);
        v.setTextViewText(R.id.title, title(context));
        v.setImageViewBitmap(R.id.bar, bar(600, 24, track));
        v.setViewVisibility(R.id.legend, legend ? View.VISIBLE : View.GONE);
        if (legend) v.setTextViewText(R.id.legend, legend());
        return v;
    }

    /** Re-reads the numbers in the background and redraws the widget and (if the service is running) the notification. */
    static void refresh(Context context, Runnable then) {
        Context app = context.getApplicationContext();
        io.execute(() -> {
            try {
                Progress p = load(app);
                updateWidgets(app, p);
                GateService service = GateService.instance;
                if (service != null && p != null) service.showProgress(p);
                if (p != null && p.remaining() == 0) Reminder.nothingLeft(app);
            } catch (RuntimeException ignored) {
            } finally {
                if (then != null) then.run();
            }
        });
    }

    private static void updateWidgets(Context context, Progress p) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        PendingIntent click = ReviewActivity.intent(context, Trigger.WIDGET);
        boolean dark = Prefs.night(context);
        int background = p == null ? background(0, dark) : background(p.behind(System.currentTimeMillis()), dark);
        for (int id : manager.getAppWidgetIds(new ComponentName(context, ProgressWidget.class))) {
            RemoteViews v;
            if (p == null) {
                v = new RemoteViews(context.getPackageName(), R.layout.progress_widget);
                v.setTextViewText(R.id.title, "Open Anki Jail to finish setup");
                v.setViewVisibility(R.id.bar, View.GONE);
                v.setViewVisibility(R.id.legend, View.GONE);
                v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(context, 2, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
            } else {
                v = p.views(context, R.layout.progress_widget, dark ? 0x33FFFFFF : 0x26000000, true);
                v.setInt(R.id.background, "setColorFilter", background);
                v.setTextColor(R.id.title, dark ? 0xFFFFFFFF : 0xFF202124);
                v.setTextColor(R.id.legend, dark ? 0xFFFFFFFF : 0xFF202124);
                v.setOnClickPendingIntent(R.id.root, click);
            }
            manager.updateAppWidget(id, v);
        }
        for (int id : manager.getAppWidgetIds(new ComponentName(context, SquareWidget.class))) {
            RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.square_widget);
            v.setImageViewBitmap(R.id.fill, (p == null ? new Progress() : p).square(240, background));
            v.setTextViewText(R.id.count, p == null ? "?" : Integer.toString(p.remaining()));
            v.setOnClickPendingIntent(R.id.root, p == null
                    ? PendingIntent.getActivity(context, 2, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE) : click);
            manager.updateAppWidget(id, v);
        }
    }
}
