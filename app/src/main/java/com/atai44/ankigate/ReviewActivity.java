package com.atai44.ankigate;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/** Tapping a reminder or a widget lands here: it closes the notification shade, starts the review and disappears. */
public class ReviewActivity extends Activity {
    private static final String EXTRA_TRIGGER = "trigger";

    /** A tap target that starts a review counted under the given trigger. */
    static PendingIntent intent(Context context, Trigger trigger) {
        Intent i = new Intent(context, ReviewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_TRIGGER, trigger.name());
        return PendingIntent.getActivity(context, 10 + trigger.ordinal(), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String name = getIntent().getStringExtra(EXTRA_TRIGGER);
        GateService.show(this, name == null ? Trigger.NOTIFICATION : Trigger.valueOf(name));
        finish();
    }
}
