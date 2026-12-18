package com.atai44.ankigate;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

/**
 * Runs while Anki Jail is on. Keeps the unlock receivers alive (they can't be declared in the
 * manifest), owns the review overlay that every trigger uses, and shows today's progress in
 * its notification.
 */
public class GateService extends Service {
    private static final String ACTION_SHOW = "com.atai44.ankigate.SHOW", ACTION_UNDO = "com.atai44.ankigate.UNDO", EXTRA_TRIGGER = "trigger";
    private static final String CHANNEL = "progress";

    /** The running service, for the other parts of the app that live in this process. */
    static volatile GateService instance;

    /** Told how a review asked for with {@link #request} ended. */
    interface Callback { void closed(ReviewOverlay.Outcome outcome); }

    /** How often the progress is re-read while the screen is on, to pick up reviews done in AnkiDroid itself. */
    private static final long REFRESH_MS = 60_000;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Progress.refresh(GateService.this, null);
            main.postDelayed(this, REFRESH_MS);
        }
    };

    private ReviewOverlay overlay;
    private Callback callback;
    private Progress progress;
    private volatile boolean foreground;
    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            long now = System.currentTimeMillis();
            new Stats(GateService.this).activeAlive(now);
            if (Intent.ACTION_SHUTDOWN.equals(i.getAction())) return;
            main.removeCallbacks(tick);
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) return;
            tick.run();
            // USER_PRESENT means the lock screen was passed. Phones with no lock screen
            // never send it, so for those the screen turning on counts as the unlock.
            if (Intent.ACTION_USER_PRESENT.equals(i.getAction()) || !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
                if (new Prefs(GateService.this).enabled()) overlay.show(Trigger.UNLOCK, new Prefs(GateService.this).cardsPerUnlock(), false, false);
            }
        }
    };

    static void start(Context context) {
        context.startForegroundService(new Intent(context, GateService.class));
    }

    /** Shows a review now, whether or not Anki Jail is on. */
    static void show(Context context, Trigger trigger) {
        context.startForegroundService(new Intent(context, GateService.class).setAction(ACTION_SHOW).putExtra(EXTRA_TRIGGER, trigger.name()));
    }

    /** Takes back the last answer of the session that just finished, while that is still possible. */
    static void undo(Context context) {
        context.startForegroundService(new Intent(context, GateService.class).setAction(ACTION_UNDO));
    }

    /** Hands AnkiDroid an answer still being held for Undo, if a session has just finished. */
    static void saveHeld() {
        GateService s = instance;
        if (s != null) s.overlay.saveHeld();
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, GateService.class));
    }

    /**
     * Asks for a review from inside the app (the app and website watcher). Returns false if
     * Anki Jail is off or a review is already up; otherwise the callback hears how it ended.
     */
    static boolean request(Trigger trigger, int cards, boolean canLeave, Callback callback) {
        GateService s = instance;
        if (s == null || !s.overlay.idle() || !new Prefs(s).enabled()) return false;
        s.callback = callback;
        if (s.overlay.show(trigger, cards, canLeave, false)) return true;
        s.callback = null;
        return false;
    }

    static boolean reviewing() {
        GateService s = instance;
        return s != null && !s.overlay.idle();
    }

    @Override public void onCreate() {
        super.onCreate();
        overlay = new ReviewOverlay(this, new ReviewOverlay.Listener() {
            @Override public void closed(Trigger trigger, ReviewOverlay.Outcome outcome) { onClosed(trigger, outcome); }
            @Override public void answered() { Progress.refresh(GateService.this, null); }
        });
        IntentFilter filter = new IntentFilter(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SHUTDOWN);
        registerReceiver(events, filter);
        instance = this;
        if (new Prefs(this).enabled()) {
            long now = System.currentTimeMillis();
            new Stats(this).activeStart(now, now - SystemClock.elapsedRealtime());
            Reminder.schedule(this);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        main.removeCallbacks(tick);
        if (getSystemService(android.os.PowerManager.class).isInteractive()) tick.run();
        Prefs prefs = new Prefs(this);
        if (intent != null && ACTION_UNDO.equals(intent.getAction())) {
            overlay.undoLast();
            Progress.refresh(this, null);
        } else if (intent != null && ACTION_SHOW.equals(intent.getAction())) {
            Trigger trigger = Trigger.valueOf(intent.getStringExtra(EXTRA_TRIGGER));
            int cards = trigger == Trigger.NOTIFICATION ? prefs.remindCards() : trigger == Trigger.WIDGET ? prefs.widgetCards() : prefs.cardsPerUnlock();
            overlay.show(trigger, cards, false, trigger == Trigger.MANUAL);
        } else if (!prefs.enabled() && !overlay.showing()) {
            stopSelf();
        }
        return START_STICKY;
    }

    private void onClosed(Trigger trigger, ReviewOverlay.Outcome outcome) {
        Callback c = callback;
        callback = null;
        if (c != null) c.closed(outcome);
        // A reminder is cleared by doing its reviews (or by there being nothing left to do); the next one is then counted from now.
        if (trigger == Trigger.NOTIFICATION && (outcome == ReviewOverlay.Outcome.DONE || outcome == ReviewOverlay.Outcome.NOTHING)) {
            Reminder.clear(this);
            Reminder.schedule(this);
        }
        Progress.refresh(this, null);
        if (!new Prefs(this).enabled()) stopSelf();
    }

    /** Puts today's progress in the notification, where it also shows on the lock screen. */
    void showProgress(Progress p) {
        progress = p;
        if (instance != this) return;
        if (p.remaining() == 0 && overlay.idle() && !overlay.canUndo()) {
            // Nothing left today: no notification. An alarm looks now and then for cards coming due.
            if (foreground) main.post(() -> {
                stopForeground(STOP_FOREGROUND_REMOVE);
                foreground = false;
                Reminder.watchForDue(this);
            });
        } else if (!foreground) {
            main.post(this::goForeground);
        } else {
            getSystemService(NotificationManager.class).notify(1, notification());
        }
    }

    private Notification notification() {
        // Tapping it starts a review, like tapping a reminder; settings are opened from the app's icon.
        PendingIntent open = ReviewActivity.intent(this, Trigger.NOTIFICATION);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentIntent(open)
                .setGroup("progress")   // its own group, or Android bundles it with the reminder and a tap on the bundle opens settings
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setOngoing(true);
        // For a little while after a session, its last answer can be taken back from here.
        if (overlay != null && overlay.canUndo()) b.addAction(new Notification.Action.Builder(null, "Undo", ReviewActivity.undoIntent(this)).build());
        Progress p = progress;
        if (p == null) return b.setContentTitle("Anki Jail is on").build();
        return b.setStyle(new Notification.DecoratedCustomViewStyle())
                .setCustomContentView(p.views(this, R.layout.progress_notification, 0x33888888, false))
                .setCustomBigContentView(p.views(this, R.layout.progress_notification, 0x33888888, true))
                .build();
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.deleteNotificationChannel("gate");   // the channel used before 0.6.0, too quiet to show on the lock screen
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Review progress", NotificationManager.IMPORTANCE_LOW);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
        Notification n = notification();
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);
        foreground = true;
    }

    @Override public void onDestroy() {
        instance = null;
        main.removeCallbacks(tick);
        unregisterReceiver(events);
        overlay.release();
        new Stats(this).activeAlive(System.currentTimeMillis());
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
