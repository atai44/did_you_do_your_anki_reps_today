package com.atai44.ankigate;

import android.app.Activity;
import android.os.Bundle;

/** Tapping a reminder lands here: it closes the notification shade, starts the review and disappears. */
public class ReviewActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        GateService.show(this, Trigger.NOTIFICATION);
        finish();
    }
}
