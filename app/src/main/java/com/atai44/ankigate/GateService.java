package com.atai44.ankigate;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.KeyguardManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps unlock receivers alive (they can't be declared in the manifest) and shows
 * the review overlay every time the phone is unlocked.
 */
public class GateService extends Service {
    static final String ACTION_SHOW_NOW = "com.atai44.ankigate.SHOW_NOW";
    private static final String CHANNEL = "gate";

    private ReviewOverlay overlay;
    private final BroadcastReceiver unlock = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            // USER_PRESENT means the lock screen was passed. Phones with no lock screen
            // never send it, so for those the screen turning on counts as the unlock.
            if (Intent.ACTION_USER_PRESENT.equals(i.getAction()) || !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
                overlay.show(false);
            }
        }
    };

    static void start(Context context) {
        context.startForegroundService(new Intent(context, GateService.class));
    }

    static void showNow(Context context) {
        context.startForegroundService(new Intent(context, GateService.class).setAction(ACTION_SHOW_NOW));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, GateService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        overlay = new ReviewOverlay(this, () -> { if (!new Prefs(this).enabled()) stopSelf(); });
        IntentFilter filter = new IntentFilter(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(unlock, filter);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        Prefs prefs = new Prefs(this);
        boolean showNow = intent != null && ACTION_SHOW_NOW.equals(intent.getAction());
        if (showNow) overlay.show(true);
        else if (!prefs.enabled() && !overlay.showing()) stopSelf();
        return START_STICKY;
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Anki Gate running", NotificationManager.IMPORTANCE_MIN));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("Anki Gate is on")
                .setContentText("A card appears each time you unlock")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);
    }

    @Override public void onDestroy() {
        unregisterReceiver(unlock);
        overlay.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
