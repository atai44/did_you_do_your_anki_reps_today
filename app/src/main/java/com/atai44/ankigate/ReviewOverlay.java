package com.atai44.ankigate;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Html;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A full-screen window drawn over every app. It shows the next due AnkiDroid card, rendered
 * with the card's own template and styling, and stays up until the card is answered (the
 * answer is saved in AnkiDroid), so Home and Back can't get around it. If AnkiDroid can't be
 * reached or nothing is due, the phone is never blocked.
 */
final class ReviewOverlay {
    /** How long "Hold to skip" must be held. Long on purpose: it's an escape hatch, not a shortcut. */
    static final long SKIP_HOLD_MS = 15_000;

    private final Context context;
    private final WindowManager wm;
    private final Anki anki;
    private final Prefs prefs;
    private final Runnable onClosed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final boolean night;
    private final int paper, ink, muted;

    private View root;
    private LinearLayout column, buttons;
    private FrameLayout cardHost;
    private WebView web;
    private TextView fallbackText, header, status;
    private Button skip;
    private boolean busy, released, answerSide;
    private Anki.Card card;
    private long shownAt;
    private int done, goal;

    ReviewOverlay(Context context, Runnable onClosed) {
        night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        this.context = new ContextThemeWrapper(context, night
                ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        paper = night ? Color.BLACK : context.getColor(R.color.paper);
        ink = night ? Color.WHITE : context.getColor(R.color.ink);
        muted = night ? Color.LTGRAY : context.getColor(R.color.muted);
        this.wm = context.getSystemService(WindowManager.class);
        this.anki = new Anki(context);
        this.prefs = new Prefs(context);
        this.onClosed = onClosed;
    }

    boolean showing() { return root != null; }

    /** Loads the next due card and, if there is one, covers the screen with it. */
    void show(boolean explain) {
        if (released || busy || root != null) return;
        if (!Settings.canDrawOverlays(context) || !anki.hasPermission()) {
            if (explain) Toast.makeText(context, "Finish setup in Anki Jail first.", Toast.LENGTH_LONG).show();
            onClosed.run();
            return;
        }
        busy = true;
        List<Long> deck = prefs.decks();
        goal = Math.max(1, prefs.cardsPerUnlock());
        done = 0;
        io.execute(() -> {
            Anki.Card next = null;
            String problem = "Nothing due.";
            try { next = anki.nextCard(deck); } catch (RuntimeException e) { problem = "Couldn't reach AnkiDroid."; }
            Anki.Card c = next;
            String why = problem;
            main.post(() -> {
                busy = false;
                if (released) return;
                if (c == null) {
                    if (explain) Toast.makeText(context, why, Toast.LENGTH_LONG).show();
                    onClosed.run();
                    return;
                }
                attach();
                showQuestion(c);
            });
        });
    }

    /** The service is going away: never show again and remove any window. */
    void release() {
        released = true;
        io.shutdownNow();
        hide();
    }

    void hide() {
        if (root == null) return;
        main.removeCallbacksAndMessages(null);
        wm.removeViewImmediate(root);
        if (web != null) web.destroy();
        web = null;
        fallbackText = null;
        cardHost = null;
        root = null;
        card = null;
        onClosed.run();
    }

    private void attach() {
        FrameLayout frame = new FrameLayout(context) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                // Swallow Back so the card can't be dismissed without answering.
                return e.getKeyCode() == KeyEvent.KEYCODE_BACK || super.dispatchKeyEvent(e);
            }
        };
        frame.setBackgroundColor(paper);

        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        frame.addView(column);
        // Draw edge to edge (under the status and navigation bars) but keep content clear of them.
        frame.setOnApplyWindowInsetsListener((v, insets) -> {
            int pad = dp(16);
            int[] bars = systemBars(insets);
            column.setPadding(pad + bars[0], pad + bars[1], pad + bars[2], pad + bars[3]);
            return insets;
        });

        header = new TextView(context);
        header.setTextColor(muted);
        header.setTextSize(14);
        column.addView(header);

        cardHost = new FrameLayout(context);
        column.addView(cardHost, new LinearLayout.LayoutParams(-1, 0, 1));
        createWebView();

        status = new TextView(context);
        status.setTextColor(ink);
        status.setVisibility(View.GONE);
        column.addView(status);

        buttons = new LinearLayout(context);
        column.addView(buttons, new LinearLayout.LayoutParams(-1, -2));

        skip = new Button(context, null, android.R.attr.borderlessButtonStyle);
        skip.setAllCaps(false);
        skip.setTextColor(muted);
        armSkip();
        LinearLayout.LayoutParams skipLp = new LinearLayout.LayoutParams(-2, -2);
        skipLp.gravity = Gravity.CENTER_HORIZONTAL;
        column.addView(skip, skipLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.OPAQUE);
        lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
        lp.setTitle("Anki Jail review");
        root = frame;
        wm.addView(frame, lp);
        if (Build.VERSION.SDK_INT >= 30 && frame.getWindowInsetsController() != null) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            frame.getWindowInsetsController().setSystemBarsAppearance(night ? 0 : light, light);
        }
    }

    /** Set once a WebView renderer has crashed or hung; later cards in this process go straight to text. */
    private static boolean webViewFailed;
    private static final long LOAD_TIMEOUT_MS = 10_000;
    private int loads;
    private boolean loaded;

    @SuppressLint("SetJavaScriptEnabled")
    private void createWebView() {
        if (webViewFailed) {
            useFallback();
            return;
        }
        try {
            web = new WebView(context);
        } catch (RuntimeException e) {
            // WebView missing or mid-update: fall back to plain text rather than block the phone.
            useFallback();
            return;
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);   // many note types use scripts, as they can in AnkiDroid
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.setBackgroundColor(paper);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true;   // links in a card must not navigate away from it
            }

            @Override public void onPageFinished(WebView v, String url) {
                loaded = true;
            }

            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                // The renderer crashed or was killed: keep the app alive and show the card as text.
                webViewFailed = true;
                main.post(ReviewOverlay.this::useFallback);
                return true;
            }
        });
        cardHost.addView(web, new FrameLayout.LayoutParams(-1, -1));
    }

    private void useFallback() {
        if (cardHost == null || fallbackText != null) return;
        if (web != null) {
            cardHost.removeView(web);
            web.destroy();
            web = null;
        }
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        fallbackText = new TextView(context);
        fallbackText.setTextColor(ink);
        fallbackText.setTextSize(22);
        fallbackText.setGravity(Gravity.CENTER);
        scroll.addView(fallbackText, new FrameLayout.LayoutParams(-1, -2));
        cardHost.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        if (card != null) render();
    }

    private void showQuestion(Anki.Card c) {
        card = c;
        answerSide = false;
        shownAt = SystemClock.elapsedRealtime();
        header.setText(goal > 1 ? (done + 1) + " / " + goal : "");
        render();
        buttons.removeAllViews();
        Button show = button("Show answer");
        show.setOnClickListener(v -> showAnswer());
        buttons.addView(show, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showAnswer() {
        answerSide = true;
        render();
        buttons.removeAllViews();
        String[] labels = CardHtml.labels(card.buttons);
        boolean times = prefs.showIntervals();
        for (int i = 0; i < labels.length; i++) {
            int ease = i + 1;
            String time = times && i < card.nextTimes.length ? card.nextTimes[i] : "";
            Button b = button(time.isEmpty() ? labels[i] : labels[i] + "\n" + time);
            b.setOnClickListener(v -> answer(ease));
            buttons.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private void render() {
        String html = answerSide ? card.answer : card.question;
        if (web != null) {
            int load = ++loads;
            loaded = false;
            web.loadDataWithBaseURL(null, CardHtml.page(html, card.css, card.ord, night, answerSide), "text/html", "utf-8", null);
            main.postDelayed(() -> {
                if (web != null && load == loads && !loaded) {   // renderer hung: never leave a blank card
                    webViewFailed = true;
                    useFallback();
                }
            }, LOAD_TIMEOUT_MS);
        } else if (fallbackText != null) {
            fallbackText.setText(Html.fromHtml(CardHtml.clean(html), Html.FROM_HTML_MODE_COMPACT));
            ((ScrollView) fallbackText.getParent()).scrollTo(0, 0);
        }
    }

    private void answer(int ease) {
        if (busy) return;
        busy = true;
        Anki.Card answered = card;
        long millis = Math.min(SystemClock.elapsedRealtime() - shownAt, 60_000);
        List<Long> deck = prefs.decks();
        io.execute(() -> {
            Anki.Card next = null;
            boolean saved;
            try {
                anki.answer(answered, ease, millis);
                saved = true;
                if (done + 1 < goal) next = anki.nextCard(deck);
            } catch (RuntimeException e) {
                saved = false;
            }
            boolean ok = saved;
            Anki.Card n = next;
            main.post(() -> {
                busy = false;
                if (root == null) return;
                if (!ok) {
                    status.setText("Couldn't save the answer in AnkiDroid.");
                    status.setVisibility(View.VISIBLE);
                    skip.setOnTouchListener(null);
                    skip.setText("Close");
                    skip.setOnClickListener(v -> hide());
                    return;
                }
                done++;
                if (n == null) hide();
                else showQuestion(n);
            });
        });
    }

    /** "Hold to skip" only works if held for SKIP_HOLD_MS; letting go starts over. */
    @SuppressLint("ClickableViewAccessibility")
    private void armSkip() {
        long seconds = SKIP_HOLD_MS / 1000;
        skip.setText("Hold " + seconds + "s to skip");
        long[] pressedAt = {0};
        Runnable tick = new Runnable() {
            @Override public void run() {
                long left = SKIP_HOLD_MS - (SystemClock.elapsedRealtime() - pressedAt[0]);
                if (left <= 0) { hide(); return; }
                skip.setText("Keep holding… " + ((left + 999) / 1000) + "s");
                main.postDelayed(this, 200);
            }
        };
        skip.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pressedAt[0] = SystemClock.elapsedRealtime();
                    main.post(tick);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    main.removeCallbacks(tick);
                    if (root != null) skip.setText("Hold " + seconds + "s to skip");
                    return true;
                default:
                    return true;
            }
        });
    }

    /** left, top, right, bottom insets of the status bar, navigation bar and display cutout. */
    private static int[] systemBars(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            return new int[] {i.left, i.top, i.right, i.bottom};
        }
        return new int[] {insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom()};
    }

    private Button button(String text) {
        Button b = new Button(context);
        b.setAllCaps(false);
        b.setText(text);
        return b;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.getResources().getDisplayMetrics());
    }
}
