package com.atai44.ankigate;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * Reminder notifications. One is posted every so often while cards are due; tapping it opens
 * a review, finishing that review clears it, and swiping it away just brings it back.
 */
public class Reminder extends BroadcastReceiver {
    private static final String FIRE = "com.atai44.ankigate.REMIND", DISMISSED = "com.atai44.ankigate.REMINDER_DISMISSED", LOOK = "com.atai44.ankigate.LOOK";
    /** With nothing left and the notification gone, how often to look for cards coming due. */
    private static final long LOOK_MS = 30 * 60_000L;
    private static final String CHANNEL = "remind";
    private static final int ID = 2;

    /** (Re)starts the countdown to the next reminder, or cancels it if reminders are off. */
    static void schedule(Context context) {
        Prefs prefs = new Prefs(context);
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        PendingIntent fire = intent(context, FIRE);
        alarms.cancel(fire);
        if (!prefs.enabled() || prefs.remindMinutes() <= 0) {
            clear(context);
            return;
        }
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + prefs.remindMinutes() * 60_000L, fire);
    }

    /** Nothing is left, so the service has dropped its notification and may be stopped by Android: look again later and bring it back when cards are due. */
    static void watchForDue(Context context) {
        context.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + LOOK_MS, intent(context, LOOK));
    }

    static void clear(Context context) {
        context.getSystemService(NotificationManager.class).cancel(ID);
    }

    /** Nothing is left to review (say, it was all done in AnkiDroid): a reminder still showing goes away and the countdown restarts. */
    static void nothingLeft(Context context) {
        for (android.service.notification.StatusBarNotification n : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
            if (n.getId() == ID) { schedule(context); clear(context); }
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        Prefs prefs = new Prefs(context);
        if (LOOK.equals(intent.getAction())) {
            if (!prefs.enabled()) return;
            PendingResult looking = goAsync();
            new Thread(() -> {
                try {
                    Progress p = Progress.load(context);
                    if (p != null && p.remaining() > 0) GateService.start(context);
                    else watchForDue(context);
                } catch (RuntimeException ignored) {
                } finally {
                    looking.finish();
                }
            }).start();
            return;
        }
        if (!prefs.enabled() || prefs.remindMinutes() <= 0) return;
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                Progress p = Progress.load(context);
                if (p != null && p.remaining() > 0) post(context, p, prefs.remindCards());
                else schedule(context);   // nothing to do now: look again later
            } finally {
                pending.finish();
            }
        }).start();
    }

    private static void post(Context context, Progress p, int cards) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Review reminders", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent review = ReviewActivity.intent(context, Trigger.NOTIFICATION);
        nm.notify(ID, new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle(cards == 1 ? "Time for a review" : "Time for " + cards + " reviews")
                .setContentText(p.title(context))
                .setContentIntent(review)
                .setGroup("reminder")
                .setDeleteIntent(intent(context, DISMISSED))
                .setAutoCancel(false)
                .build());
    }

    private static PendingIntent intent(Context context, String action) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, Reminder.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }
}
