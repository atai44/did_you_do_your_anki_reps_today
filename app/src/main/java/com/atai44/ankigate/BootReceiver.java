package com.atai44.ankigate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts the unlock listener after a reboot or an app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (new Prefs(context).enabled()) GateService.start(context);
    }
}
