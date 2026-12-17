package com.atai44.ankigate;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Icons for the apps and websites in the list: the app's own icon, or the site's favicon (fetched once from the site and kept). */
final class Icons {
    private static final Set<String> fetching = new HashSet<>();

    private Icons() { }

    /** Never null: falls back to the first letter in a circle. {@code loaded} runs on the main thread if a site icon arrives later. */
    static Drawable of(Context context, boolean site, String id, String label, Runnable loaded) {
        if (!site) {
            try {
                return context.getPackageManager().getApplicationIcon(id);
            } catch (PackageManager.NameNotFoundException e) {
                return letter(context, label);
            }
        }
        File file = new File(new File(context.getFilesDir(), "icons"), id + ".png");
        if (file.isFile()) {
            Bitmap b = BitmapFactory.decodeFile(file.getPath());
            if (b != null) return new BitmapDrawable(context.getResources(), b);
        }
        synchronized (fetching) {
            if (fetching.add(id)) new Thread(() -> fetch(file, id, loaded)).start();   // tried once per run of the app
        }
        return letter(context, label);
    }

    private static void fetch(File file, String domain, Runnable loaded) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://" + domain + "/favicon.ico").openConnection();
            c.setConnectTimeout(8_000);
            c.setReadTimeout(8_000);
            c.setInstanceFollowRedirects(true);
            Bitmap b;
            try (InputStream in = c.getInputStream()) {
                b = BitmapFactory.decodeStream(in);
            } finally {
                c.disconnect();
            }
            if (b == null) return;
            file.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(file)) {
                b.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            if (loaded != null) new Handler(Looper.getMainLooper()).post(loaded);
        } catch (Exception ignored) {
            // No network or no icon: the letter stays.
        }
    }

    private static Drawable letter(Context context, String label) {
        int size = (int) (48 * context.getResources().getDisplayMetrics().density);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF5F6368);
        c.drawCircle(size / 2f, size / 2f, size / 2f, p);
        p.setColor(0xFFFFFFFF);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(size * 0.5f);
        String first = label.isEmpty() ? "?" : label.substring(0, label.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
        c.drawText(first, size / 2f, size / 2f - (p.ascent() + p.descent()) / 2, p);
        return new BitmapDrawable(context.getResources(), b);
    }
}
