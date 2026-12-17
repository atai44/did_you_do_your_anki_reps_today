package com.atai44.ankigate;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import java.util.Locale;
import java.util.function.IntConsumer;

/** A dialog for choosing any color: a wheel (hue around, paler toward the middle), a brightness slider and a hex box. */
final class ColorPicker {
    private ColorPicker() { }

    /** "#1e88e5", "1E88E5" -> the color; anything else -> 0. */
    static int parse(String hex) {
        String s = hex.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() != 6) return 0;
        try { return 0xFF000000 | Integer.parseInt(s, 16); } catch (NumberFormatException e) { return 0; }
    }

    static String hex(int color) { return String.format(Locale.US, "#%06X", color & 0xFFFFFF); }

    /** {@code useDefault} may be null; otherwise a "Default" button runs it. */
    static void show(Context context, String title, int initial, IntConsumer save, Runnable useDefault) {
        float d = context.getResources().getDisplayMetrics().density;
        float[] hsv = new float[3];
        Color.colorToHSV(initial, hsv);
        boolean[] syncing = {false};

        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setGravity(Gravity.CENTER_HORIZONTAL);
        form.setPadding((int) (24 * d), (int) (16 * d), (int) (24 * d), 0);
        Wheel wheel = new Wheel(context, hsv);
        form.addView(wheel, new LinearLayout.LayoutParams((int) (220 * d), (int) (220 * d)));
        SeekBar brightness = new SeekBar(context);
        brightness.setMax(100);
        brightness.setProgress(Math.round(hsv[2] * 100));
        brightness.setContentDescription("Brightness");
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(-1, -2);
        wide.topMargin = (int) (12 * d);
        form.addView(brightness, wide);
        EditText hex = new EditText(context);
        hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        hex.setSingleLine(true);
        hex.setGravity(Gravity.CENTER);
        hex.setText(hex(initial));
        form.addView(hex, new LinearLayout.LayoutParams(-1, -2));

        Runnable changed = () -> {
            wheel.invalidate();
            if (syncing[0]) return;
            syncing[0] = true;
            hex.setText(hex(Color.HSVToColor(hsv)));
            syncing[0] = false;
        };
        wheel.changed = changed;
        brightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                hsv[2] = progress / 100f;
                changed.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                int typed = parse(s.toString());
                if (syncing[0] || typed == 0) return;
                syncing[0] = true;
                Color.colorToHSV(typed, hsv);
                brightness.setProgress(Math.round(hsv[2] * 100));
                wheel.invalidate();
                syncing[0] = false;
            }
        });

        AlertDialog.Builder b = new AlertDialog.Builder(context).setTitle(title).setView(form)
                .setPositiveButton("Save", (dialog, which) -> save.accept(Color.HSVToColor(hsv)))
                .setNegativeButton("Cancel", null);
        if (useDefault != null) b.setNeutralButton("Default", (dialog, which) -> useDefault.run());
        b.show();
    }

    private static final class Wheel extends View {
        private final float[] hsv;
        private final Paint hue = new Paint(Paint.ANTI_ALIAS_FLAG), pale = new Paint(Paint.ANTI_ALIAS_FLAG),
                dim = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        Runnable changed;

        Wheel(Context context, float[] hsv) {
            super(context);
            this.hsv = hsv;
            mark.setStyle(Paint.Style.STROKE);
        }

        private float radius() { return Math.min(getWidth(), getHeight()) / 2f - 8 * getResources().getDisplayMetrics().density; }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            float cx = w / 2f, cy = h / 2f;
            hue.setShader(new SweepGradient(cx, cy,
                    new int[] {0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000}, null));
            pale.setShader(new RadialGradient(cx, cy, Math.max(1, radius()), 0xFFFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = radius(), d = getResources().getDisplayMetrics().density;
            c.drawCircle(cx, cy, r, hue);
            c.drawCircle(cx, cy, r, pale);
            dim.setColor(Color.argb(Math.round(255 * (1 - hsv[2])), 0, 0, 0));
            c.drawCircle(cx, cy, r, dim);
            double angle = Math.toRadians(hsv[0]);
            float x = cx + (float) Math.cos(angle) * hsv[1] * r, y = cy + (float) Math.sin(angle) * hsv[1] * r;
            mark.setColor(Color.BLACK);
            mark.setStrokeWidth(4 * d);
            c.drawCircle(x, y, 9 * d, mark);
            mark.setColor(Color.WHITE);
            mark.setStrokeWidth(2 * d);
            c.drawCircle(x, y, 9 * d, mark);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float dx = e.getX() - getWidth() / 2f, dy = e.getY() - getHeight() / 2f;
            hsv[0] = (float) ((Math.toDegrees(Math.atan2(dy, dx)) + 360) % 360);
            hsv[1] = (float) Math.min(1, Math.hypot(dx, dy) / Math.max(1, radius()));
            if (changed != null) changed.run();
            return true;
        }
    }
}
