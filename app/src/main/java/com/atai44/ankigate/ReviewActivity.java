package com.atai44.ankigate;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/** Tapping a reminder or a widget lands here: it closes the notification shade, starts the review and disappears. */
public class ReviewActivity extends Activity {
    private static final String EXTRA_TRIGGER = "trigger", EXTRA_UNDO = "undo";

    /** A tap target that starts a review counted under the given trigger. */
    static PendingIntent intent(Context context, Trigger trigger) {
        Intent i = new Intent(context, ReviewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_TRIGGER, trigger.name());
        return PendingIntent.getActivity(context, 10 + trigger.ordinal(), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** A tap target that takes back the last answer and shows its card again. */
    static PendingIntent undoIntent(Context context) {
        Intent i = new Intent(context, ReviewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_UNDO, true);
        return PendingIntent.getActivity(context, 9, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String name = getIntent().getStringExtra(EXTRA_TRIGGER);
        if (getIntent().getBooleanExtra(EXTRA_UNDO, false)) GateService.undo(this);
        else GateService.show(this, name == null ? Trigger.NOTIFICATION : Trigger.valueOf(name));
        finish();
    }
}
