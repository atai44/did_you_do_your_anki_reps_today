package com.atai44.ankigate;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Notices when one of the chosen apps or websites is on screen and asks for reviews there:
 * every so many minutes, after every tap, or until nothing is due. It needs to be an
 * accessibility service because that is the only way Android lets an app see which app is in
 * front and what address a browser is showing.
 */
public class WatchService extends AccessibilityService {
    /** Address-bar view ids of the common browsers (Chrome and its relatives, Firefox, Samsung, DuckDuckGo, Opera). */
    private static final String[] URL_BARS = {"url_bar", "mozac_browser_toolbar_url_view", "location_bar_edit_text", "omnibarTextInput", "url_field"};
    /** After finding nothing due, don't ask AnkiDroid again for this long. */
    private static final long QUIET_MS = 60_000;
    private static final long TAP_DELAY_MS = 700;
    private static final long RETRY_MS = 3_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Long> lastReview = new HashMap<>();
    private final Runnable check = this::check;
    private Prefs prefs;
    private String foreground = "", site = "";
    private Prefs.Target active;
    /** Set when a review was skipped: the app or site may then be used until it's left. */
    private boolean pass;
    private boolean leaving;
    private long quietUntil;
    private View tapWatcher;

    static boolean enabled(Context context) {
        String on = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return on != null && on.contains(new ComponentName(context, WatchService.class).flattenToString());
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // AnkiDroid coming up must find the last answer already saved.
        if (event.getPackageName() != null && Anki.PACKAGE.contentEquals(event.getPackageName())) GateService.saveHeld();
        look();
        check();
    }

    /**
     * Notes which app is in front and, in a browser, which site. Returns the package in front
     * right now, or null if that is our own review, the notification shade or unknown (those
     * sit on top of the app; they don't mean it was left).
     */
    private String look() {
        List<Prefs.Target> targets = prefs.targets();
        if (targets.isEmpty()) {   // nothing to watch for: don't look at the screen at all
            foreground = site = "";
            return null;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null) return null;
        String pkg = root.getPackageName().toString();
        if (pkg.equals(getPackageName()) || pkg.equals("com.android.systemui")) return null;
        if (!pkg.equals(foreground)) {
            foreground = pkg;
            site = "";
        }
        boolean sites = false;
        for (Prefs.Target t : targets) sites |= t.site;
        String shown = sites ? address(root, pkg) : null;
        if (shown != null) site = shown;
        return pkg;
    }

    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        watchTaps(false);
        super.onDestroy();
    }

    /** The host of the page the browser is showing, "" if it isn't on a page, or null if this window has no address bar in sight. */
    private static String address(AccessibilityNodeInfo root, String pkg) {
        for (String id : URL_BARS) {
            List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByViewId(pkg + ":id/" + id);
            if (found == null || found.isEmpty()) continue;
            // While the address is being typed, the bar holds the browser's guess at what is meant
            // ("i" becomes "instagram.com"), not where the browser is: wait until it's let go.
            if (found.get(0).isFocused()) return null;
            CharSequence text = found.get(0).getText();
            return text == null ? "" : host(text.toString());
        }
        return null;
    }

    /** "https://m.youtube.com/watch?v=1" -> "m.youtube.com"; anything that isn't an address -> "". */
    static String host(String address) {
        String s = address.trim().toLowerCase(Locale.ROOT);
        int scheme = s.indexOf("://");
        if (scheme >= 0) s = s.substring(scheme + 3);
        for (char end : new char[] {'/', '?', '#', ':'}) {
            int at = s.indexOf(end);
            if (at >= 0) s = s.substring(0, at);
        }
        return s.contains(" ") || !s.contains(".") ? "" : s;
    }

    /** True if the host is the site's domain or one of its subdomains. */
    static boolean onSite(String host, String domain) {
        return !domain.isEmpty() && (host.equals(domain) || host.endsWith("." + domain));
    }

    /** What the user typed for a website, reduced to its domain: "https://www.YouTube.com/feed" -> "youtube.com". */
    static String domain(String typed) {
        String h = host(typed);
        return h.startsWith("www.") ? h.substring(4) : h;
    }

    private Prefs.Target match() {
        for (Prefs.Target t : prefs.targets()) {
            if (t.site ? onSite(site, t.id) : t.id.equals(foreground)) return t;
        }
        return null;
    }

    private static boolean same(Prefs.Target a, Prefs.Target b) {
        return a == b || (a != null && b != null && a.site == b.site && a.id.equals(b.id) && a.mode == b.mode && a.cards == b.cards);
    }

    /** Decides whether the app or site in front owes a review right now. */
    private void check() {
        main.removeCallbacks(check);
        if (leaving) return;
        Prefs.Target t = match();
        if (!same(t, active)) {
            active = t;
            pass = false;
            quietUntil = 0;
        }
        watchTaps(t != null && t.mode == Prefs.Target.EVERY_TAP && !pass);
        if (t == null || pass) return;
        long now = SystemClock.elapsedRealtime();
        if (now < quietUntil) {
            if (t.mode != Prefs.Target.EVERY_TAP) main.postDelayed(check, quietUntil - now);
            return;
        }
        if (t.mode == Prefs.Target.UNTIL_DONE) {
            review(t, 0);
        } else if (t.mode > 0) {
            Long last = lastReview.get(key(t));
            long due = last == null ? now : last + Math.round(t.mode * 60_000);
            if (now >= due) review(t, t.cards);
            else main.postDelayed(check, due - now);
        }
    }

    private static String key(Prefs.Target t) { return (t.site ? "site " : "app ") + t.id; }

    private void review(Prefs.Target t, int cards) {
        boolean untilDone = t.mode == Prefs.Target.UNTIL_DONE;
        boolean asked = GateService.request(t.site ? Trigger.WEBSITE : Trigger.APP, cards, untilDone, outcome -> {
            long now = SystemClock.elapsedRealtime();
            lastReview.put(key(t), now);
            switch (outcome) {
                case SKIPPED: pass = true; break;
                case LEFT: leave(t); return;
                case NOTHING: quietUntil = now + QUIET_MS; break;
                default: break;
            }
            // In "until done" mode a finished session means nothing is due; look again in a while in case something comes due.
            if (untilDone && outcome == ReviewOverlay.Outcome.DONE) quietUntil = now + QUIET_MS;
            main.post(check);
        });
        // Anki Jail is off, still starting, or showing another review: look again shortly (taps simply don't count).
        if (!asked && t.mode != Prefs.Target.EVERY_TAP) main.postDelayed(check, RETRY_MS);
    }

    /** Gets out of the app (Home), or off the site (a new blank tab in the same browser; the page stays in its own tab). */
    private void leave(Prefs.Target t) {
        if (!t.site) {
            performGlobalAction(GLOBAL_ACTION_HOME);
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("about:blank"))
                    .setPackage(foreground)
                    .putExtra("create_new_tab", true)   // Browser.EXTRA_CREATE_NEW_TAB
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            performGlobalAction(GLOBAL_ACTION_HOME);
        }
        // Give the browser a moment to switch tabs before looking again.
        leaving = true;
        main.postDelayed(() -> {
            leaving = false;
            look();
            Prefs.Target on = match();
            if (on != null && on.site) {   // the browser didn't open a tab: go Home, and don't ask again on the way out
                active = on;
                pass = true;
                performGlobalAction(GLOBAL_ACTION_HOME);
            }
            check();
        }, 1500);
    }

    /**
     * "Every tap" needs to see taps anywhere in the app. An invisible, zero-sized window that
     * asks to hear about touches outside itself gets told about each one without getting in the way.
     */
    private void watchTaps(boolean on) {
        WindowManager wm = getSystemService(WindowManager.class);
        if (!on) {
            if (tapWatcher != null) wm.removeViewImmediate(tapWatcher);
            tapWatcher = null;
            return;
        }
        if (tapWatcher != null) return;
        View v = new View(this);
        v.setOnTouchListener((view, e) -> {
            // Taps on the review itself (answering a card) don't count.
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE && !GateService.reviewing()) {
                main.removeCallbacks(tapped);
                main.postDelayed(tapped, TAP_DELAY_MS);
            }
            return false;
        });
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(0, 0,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        try {
            wm.addView(v, lp);
            tapWatcher = v;
        } catch (RuntimeException ignored) { }
    }

    private final Runnable tapped = this::tapped;

    /**
     * Runs a moment after a tap. The tap may have been Home, Back or a swipe out of the app,
     * so look again first: it only counts if the app or site is still in front.
     */
    private void tapped() {
        String front = look();
        check();
        Prefs.Target t = active;
        if (front == null || !front.equals(foreground)) return;
        if (t == null || t.mode != Prefs.Target.EVERY_TAP || pass || leaving || SystemClock.elapsedRealtime() < quietUntil) return;
        review(t, t.cards);
    }
}
