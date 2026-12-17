package com.atai44.ankigate;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

/** Home (and, where the phone allows it, lock) screen widget showing today's review progress. Tapping it opens AnkiDroid. */
public class ProgressWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        PendingResult pending = goAsync();
        Progress.refresh(context, pending::finish);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, android.os.Bundle options) {
        Progress.refresh(context, null);   // resized: the deck list may now fit, or no longer fit
    }
}
