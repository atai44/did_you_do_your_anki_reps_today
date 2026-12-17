package com.atai44.ankigate;

/** What caused a review to be shown. Used for stats and to decide what the overlay offers. */
enum Trigger {
    UNLOCK("Unlock"),
    NOTIFICATION("Notification"),
    APP("App"),
    WEBSITE("Website"),
    WIDGET("Widget"),
    MANUAL("Try it now");

    final String label;

    Trigger(String label) { this.label = label; }
}
