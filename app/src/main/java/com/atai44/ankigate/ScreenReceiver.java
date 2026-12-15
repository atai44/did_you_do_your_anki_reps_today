package com.atai44.ankigate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The next time the default Home activity resumes after screen-off, it asks for one review. */
public final class ScreenReceiver extends BroadcastReceiver {
 @Override public void onReceive(Context context, Intent intent) { if(Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) new GateStore(context).requireReview(); }
}
