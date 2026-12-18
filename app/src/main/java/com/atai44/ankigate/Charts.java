package com.atai44.ankigate;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** The two pictures in Stats: reviews per day (with the running total) and the hours reviews were finished at. */
final class Charts {
    /** One colour per trigger, in the order of {@link Trigger}. */
    static final int[] COLORS = {0xFF1E88E5, 0xFFF9A825, 0xFF8E24AA, 0xFF00897B, 0xFF3949AB, 0xFF757575};

    private Charts() { }

    /** Running totals: {@code before} plus each day's cards in turn. */
    static long[] cumulative(long before, List<int[]> days) {
        long[] out = new long[days.size()];
        long sum = before;
        for (int i = 0; i < out.length; i++) {
            for (int n : days.get(i)) sum += n;
            out[i] = sum;
        }
        return out;
    }

    /** How many of these moments fall in each hour of the day (local time). */
    static int[] hours(Iterable<Long> times) {
        int[] out = new int[24];
        Calendar c = Calendar.getInstance();
        for (long t : times) {
            c.setTimeInMillis(t);
            out[c.get(Calendar.HOUR_OF_DAY)]++;
        }
        return out;
    }

    private static Paint text(View v, int color, float sp, Paint.Align align) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(sp * v.getResources().getDisplayMetrics().scaledDensity);
        p.setTextAlign(align);
        return p;
    }

    /**
     * A bar per day, stacked by what set the review off (scale: top left), and a line for
     * all cards so far (scale: right edge).
     */
    static final class Cards extends View {
        private final List<int[]> days;
        private final long[] total;
        private final String first, last;
        private final int ink, muted, grid;

        Cards(Context context, List<int[]> days, long before, String first, String last) {
            super(context);
            this.days = days;
            this.total = cumulative(before, days);
            this.first = first;
            this.last = last;
            ink = context.getColor(R.color.ink);
            muted = context.getColor(R.color.muted);
            grid = context.getColor(R.color.band);
        }

        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            Paint label = text(this, muted, 11, Paint.Align.LEFT);
            long top = Math.max(1, total.length == 0 ? 1 : total[total.length - 1]);
            int most = 1;
            for (int[] day : days) { int sum = 0; for (int x : day) sum += x; most = Math.max(most, sum); }
            // Room for the numbers and for the name written above each axis.
            float left = Math.max(label.measureText(Integer.toString(most)), label.measureText("a day") - 14 * d) + 6 * d;
            float right = getWidth() - Math.max(label.measureText(Long.toString(top)), label.measureText("total") - 14 * d) - 8 * d;
            float topY = 24 * d, bottom = getHeight() - 18 * d, h = bottom - topY;
            int n = days.size();

            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(grid);
            p.setStrokeWidth(d);
            for (int i = 0; i <= 2; i++) c.drawLine(left, bottom - h * i / 2, right, bottom - h * i / 2, p);

            float slot = (right - left) / Math.max(1, n), gap = Math.min(4 * d, slot * 0.2f);
            for (int i = 0; i < n; i++) {
                float y = bottom;
                for (int t = 0; t < days.get(i).length; t++) {
                    float part = h * days.get(i)[t] / most;
                    if (part == 0) continue;
                    p.setColor(COLORS[t % COLORS.length]);
                    c.drawRect(left + i * slot + gap / 2, y - part, left + (i + 1) * slot - gap / 2, y, p);
                    y -= part;
                }
            }

            p.setColor(ink);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * d);
            Path line = new Path();
            for (int i = 0; i < n; i++) {
                float x = left + (i + 0.5f) * slot, y = bottom - h * total[i] / top;
                if (i == 0) line.moveTo(x, y); else line.lineTo(x, y);
            }
            c.drawPath(line, p);

            // Left: reviews in a day (the bars). Right: all reviews so far (the line).
            label.setTextAlign(Paint.Align.RIGHT);
            for (int i = 0; i <= 2; i++) {
                if (i == 1 && most % 2 != 0) continue;
                c.drawText(Integer.toString(most * i / 2), left - 5 * d, bottom - h * i / 2 + 4 * d, label);
            }
            label.setTextAlign(Paint.Align.LEFT);
            c.drawText("a day", 0, 11 * d, label);
            c.drawText(first, left, getHeight() - 4 * d, label);
            label.setTextAlign(Paint.Align.RIGHT);
            c.drawText(last, right, getHeight() - 4 * d, label);
            label.setTextAlign(Paint.Align.LEFT);
            label.setColor(ink);
            for (int i = 0; i <= 2; i++) c.drawText(Long.toString(top * i / 2), right + 6 * d, bottom - h * i / 2 + 4 * d, label);
            label.setTextAlign(Paint.Align.RIGHT);
            c.drawText("total", getWidth(), 11 * d, label);
        }
    }

    /** A bar per hour of the day: on how many days the reviews were finished in that hour. */
    static final class Finish extends View {
        private final int[] hours;
        private final int accent, muted, grid;

        Finish(Context context, int[] hours) {
            super(context);
            this.hours = hours;
            accent = Prefs.highlight(context);
            muted = context.getColor(R.color.muted);
            grid = context.getColor(R.color.band);
        }

        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            int most = 1;
            for (int n : hours) most = Math.max(most, n);
            Paint label = text(this, muted, 11, Paint.Align.RIGHT);
            float left = label.measureText(Integer.toString(most)) + 6 * d;
            float topY = 16 * d, bottom = getHeight() - 18 * d, h = bottom - topY, slot = (getWidth() - left) / 24f;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(grid);
            p.setStrokeWidth(d);
            for (int i = 0; i <= 2; i++) c.drawLine(left, bottom - h * i / 2, getWidth(), bottom - h * i / 2, p);
            p.setColor(accent);
            for (int i = 0; i < 24; i++) {
                if (hours[i] > 0) c.drawRect(left + i * slot + d, bottom - h * hours[i] / most, left + (i + 1) * slot - d, bottom, p);
            }
            // Left: on how many days.
            for (int i = 0; i <= 2; i++) {
                if (i == 1 && most % 2 != 0) continue;
                c.drawText(Integer.toString(most * i / 2), left - 5 * d, bottom - h * i / 2 + 4 * d, label);
            }
            label.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < 24; i += 6) c.drawText(String.format(Locale.US, "%02d:00", i), left + (i + 0.5f) * slot + (i == 0 ? 10 * d : 0), getHeight() - 4 * d, label);
        }
    }
}
