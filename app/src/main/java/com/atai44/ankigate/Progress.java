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
    /** One colour per deck, in the order the decks are listed. */
    static final int[] COLORS = {0xFF4FC3F7, 0xFFFFB74D, 0xFFBA68C8, 0xFF4DB6AC, 0xFFF06292, 0xFFDCE775};
    static final int NEUTRAL = 0, AHEAD = 1, BEHIND = 2, FAR_BEHIND = 3;
    /** By this long after the Anki day starts, everything is expected to be done. */
    private static final long EXPECTED_DAY_MS = 20 * 60 * 60 * 1000L;
    private static final int LEGEND_MIN_HEIGHT_DP = 100;
    private static final ExecutorService io = Executors.newSingleThreadExecutor();

    final List<String> names = new ArrayList<>();
    final List<Integer> remaining = new ArrayList<>();
    /** Per deck; -1 where AnkiDroid can't say. */
    final List<Integer> done = new ArrayList<>();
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
            List<Long> order = new Prefs(context).decks();
            List<Anki.Deck> decks = new ArrayList<>();
            if (order.isEmpty()) {
                decks.add(anki.selected());
            } else {
                List<Anki.Deck> all = anki.decks();
                for (long id : order) { Anki.Deck d = Anki.find(all, id); if (d != null) decks.add(d); }
            }
            for (Anki.Deck d : decks) {
                p.names.add(d.name.substring(d.name.lastIndexOf("::") + 1).replace(":", ""));
                p.remaining.add(d.due);
                p.done.add(anki.doneToday(d));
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

    /** How far through today's reviews compared with how far through the day it is. */
    int pace(long now) {
        int left = remaining(), did = done();
        if (left == 0) return did == 0 ? NEUTRAL : AHEAD;
        if (did < 0) return NEUTRAL;
        return pace(did / (double) (did + left), (now - Stats.dayStart(now)) / (double) EXPECTED_DAY_MS);
    }

    static int pace(double doneFraction, double dayFraction) {
        double expected = Math.min(1, dayFraction);
        if (doneFraction >= expected) return AHEAD;
        return doneFraction >= expected - 0.25 ? BEHIND : FAR_BEHIND;
    }

    String title(Context context) {
        int left = remaining();
        if (left == 0) {
            return finishedAt == 0 ? "No reviews left" : "All done at " + DateFormat.getTimeFormat(context).format(new Date(finishedAt));
        }
        return left + " left  ·  about " + eta(Math.round(left * secondsPerCard));
    }

    static String eta(long seconds) {
        long minutes = Math.max(1, Math.round(seconds / 60.0));
        return minutes < 60 ? minutes + " min" : minutes / 60 + " h " + minutes % 60 + " min";
    }

    /** "● Deck 12   ● Other 3", each dot in its deck's colour. */
    CharSequence legend() {
        SpannableStringBuilder out = new SpannableStringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (out.length() > 0) out.append("    ");
            int at = out.length();
            out.append("●");
            out.setSpan(new ForegroundColorSpan(COLORS[i % COLORS.length]), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.append(' ').append(names.get(i)).append(' ').append(Integer.toString(remaining.get(i)));
        }
        return out;
    }

    /** Segment widths for the bar: first what's done in each deck, then what's left in each. Fractions of the whole. */
    float[] segments() {
        int n = names.size();
        float total = 0;
        float[] out = new float[2 * n];
        for (int i = 0; i < n; i++) {
            out[i] = Math.max(0, done.get(i));
            out[n + i] = remaining.get(i);
            total += out[i] + out[n + i];
        }
        for (int i = 0; i < out.length; i++) out[i] = total == 0 ? 0 : out[i] / total;
        return out;
    }

    /** The bar: done cards faded on the left, cards still to do in full colour on the right. */
    Bitmap bar(int width, int height, int track) {
        Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Path round = new Path();
        round.addRoundRect(0, 0, width, height, height / 2f, height / 2f, Path.Direction.CW);
        c.clipPath(round);
        c.drawColor(track);
        Paint paint = new Paint();
        float[] seg = segments();
        int n = names.size();
        float x = 0;
        for (int i = 0; i < seg.length; i++) {
            int color = COLORS[(i % n) % COLORS.length];
            paint.setColor(i < n ? (color & 0x00FFFFFF) | 0x59000000 : color);
            float w = seg[i] * width;
            c.drawRect(x, 0, x + w, height, paint);
            x += w;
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
            } catch (RuntimeException ignored) {
            } finally {
                if (then != null) then.run();
            }
        });
    }

    private static void updateWidgets(Context context, Progress p) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, ProgressWidget.class));
        if (ids.length == 0) return;
        Intent open = context.getPackageManager().getLaunchIntentForPackage(Anki.PACKAGE);
        if (open == null) open = new Intent(context, MainActivity.class);
        PendingIntent click = PendingIntent.getActivity(context, 2, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        for (int id : ids) {
            RemoteViews v;
            if (p == null) {
                v = new RemoteViews(context.getPackageName(), R.layout.progress_widget);
                v.setTextViewText(R.id.title, "Open Anki Jail to finish setup");
                v.setViewVisibility(R.id.bar, View.GONE);
                v.setViewVisibility(R.id.legend, View.GONE);
            } else {
                // The deck list only fits when the widget is at least two rows tall.
                boolean tall = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) >= LEGEND_MIN_HEIGHT_DP;
                v = p.views(context, R.layout.progress_widget, 0x33FFFFFF, tall);
                int[] backgrounds = {R.drawable.widget_neutral, R.drawable.widget_green, R.drawable.widget_amber, R.drawable.widget_red};
                v.setInt(R.id.root, "setBackgroundResource", backgrounds[p.pace(System.currentTimeMillis())]);
            }
            v.setOnClickPendingIntent(R.id.root, click);
            manager.updateAppWidget(id, v);
        }
    }
}
