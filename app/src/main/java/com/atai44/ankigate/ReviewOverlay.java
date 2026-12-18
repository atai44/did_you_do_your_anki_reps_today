package com.atai44.ankigate;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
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
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.util.Collections;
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
    /** How long Skip must be held. Long on purpose: it's an escape hatch, not a shortcut. */
    static final long SKIP_HOLD_MS = 15_000;

    /** How a review session ended. */
    enum Outcome { DONE, SKIPPED, LEFT, NOTHING }

    interface Listener {
        /** A session ended, or never started because nothing was due. */
        void closed(Trigger trigger, Outcome outcome);
        /** A card was answered and saved. */
        void answered();
    }

    private final Context context;
    private final WindowManager wm;
    private final Anki anki;
    private final Prefs prefs;
    private final Stats stats;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final boolean night;
    private final int paper, ink, muted;

    private View root;
    private LinearLayout column, buttons;
    private FrameLayout cardHost;
    private WebView web;
    private TextView fallbackText, header, status, skip, leave;
    private SkipRing ring;
    private MediaPlayer player;
    private List<String> sounds = Collections.emptyList();
    private boolean busy, released, answerSide;
    private Anki.Card card;
    private long shownAt;

    /**
     * AnkiDroid can't take an answer back, so the latest answer is held here and only handed
     * over when the next card is answered, the session ends, or the Undo chance runs out.
     */
    private static final class Pending {
        final Anki.Card card; final int ease; final long millis; final Trigger trigger;
        Pending(Anki.Card card, int ease, long millis, Trigger trigger) { this.card = card; this.ease = ease; this.millis = millis; this.trigger = trigger; }
    }
    private Pending pending;
    /** The deck (as in the priority list) with one card answered here that AnkiDroid doesn't know about yet; 0 if none. */
    static volatile long held;
    /** The card to show after the current one, fetched while the current one is being read. */
    private Anki.Card upNext;
    private boolean upNextReady, waitingForNext;
    private TextView undo;
    private View undoPill;
    private final Runnable pillTimeout = this::flush;
    /** How long Undo stays on screen after the last card of a session. */
    static long UNDO_MS = 4_000;   // not final: tests on a slow emulator lengthen it
    private int done, goal;
    private Trigger trigger = Trigger.UNLOCK;
    private boolean canLeave;

    ReviewOverlay(Context context, Listener listener) {
        night = Prefs.night(context);
        this.context = new ContextThemeWrapper(context, night
                ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        paper = night ? Color.BLACK : context.getColor(R.color.paper);
        ink = night ? Color.WHITE : context.getColor(R.color.ink);
        muted = night ? Color.LTGRAY : context.getColor(R.color.muted);
        this.wm = context.getSystemService(WindowManager.class);
        this.anki = new Anki(context);
        this.prefs = new Prefs(context);
        this.stats = new Stats(context);
        this.listener = listener;
    }

    boolean showing() { return root != null; }
    boolean idle() { return !released && !busy && root == null; }

    /**
     * Loads the next due card and, if there is one, covers the screen with it.
     * {@code cards} is how many must be answered; 0 means keep going until nothing is due.
     * Returns false (and does nothing) if a review is already up.
     */
    boolean show(Trigger trigger, int cards, boolean canLeave, boolean explain) {
        if (!idle()) return false;
        if (!Settings.canDrawOverlays(context) || !anki.hasPermission()) {
            if (explain) Toast.makeText(context, "Finish setup in Anki Jail first.", Toast.LENGTH_LONG).show();
            listener.closed(trigger, Outcome.NOTHING);
            return true;
        }
        flush();   // an answer still waiting for its Undo chance goes to AnkiDroid before the next card is asked for
        busy = true;
        this.trigger = trigger;
        this.canLeave = canLeave;
        List<Long> deck = prefs.decks();
        goal = Math.max(0, cards);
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
                    listener.closed(trigger, Outcome.NOTHING);
                    return;
                }
                attach();
                showQuestion(c);
            });
        });
        return true;
    }

    /** The service is going away: never show again and remove any window. */
    void release() {
        released = true;
        hide(Outcome.SKIPPED);
        flush();
        io.shutdown();   // lets the last answer be saved
    }

    private void hide(Outcome outcome) {
        if (root == null) return;
        main.removeCallbacksAndMessages(null);
        stopSound();
        wm.removeViewImmediate(root);
        if (web != null) web.destroy();
        web = null;
        fallbackText = null;
        cardHost = null;
        root = null;
        card = null;
        undo = null;
        upNext = null;
        upNextReady = waitingForNext = false;
        // Finished normally: leave a moment to take the last answer back. Otherwise save it now.
        if (outcome == Outcome.DONE && pending != null && !released) showUndoPill();
        else flush();
        listener.closed(trigger, outcome);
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
        // The answer buttons run from side to side and sit directly on top of the navigation bar.
        frame.setOnApplyWindowInsetsListener((v, insets) -> {
            int[] bars = systemBars(insets);
            column.setPadding(bars[0], bars[1], bars[2], bars[3]);
            return insets;
        });

        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        header = new TextView(context);
        header.setTextColor(muted);
        header.setTextSize(14);
        header.setSingleLine(true);
        header.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.setPadding(dp(16), dp(12), dp(8), dp(12));
        top.addView(header, new LinearLayout.LayoutParams(0, -2, 1));
        undo = link("Undo");
        undo.setVisibility(View.GONE);
        undo.setOnClickListener(v -> undo());
        top.addView(undo);
        leave = link("Leave");
        leave.setVisibility(canLeave ? View.VISIBLE : View.GONE);
        leave.setOnClickListener(v -> hide(Outcome.LEFT));
        top.addView(leave);
        skip = link("Skip");
        top.addView(skip);
        column.addView(top);

        cardHost = new FrameLayout(context);
        column.addView(cardHost, new LinearLayout.LayoutParams(-1, 0, 1));
        createWebView();

        status = new TextView(context);
        status.setTextColor(ink);
        status.setPadding(dp(16), dp(8), dp(16), dp(8));
        status.setVisibility(View.GONE);
        column.addView(status);

        buttons = new LinearLayout(context);
        column.addView(buttons, new LinearLayout.LayoutParams(-1, dp(BAR_DP)));

        ring = new SkipRing(context);
        ring.setVisibility(View.GONE);
        frame.addView(ring, new FrameLayout.LayoutParams(dp(160), dp(160), Gravity.CENTER));
        armSkip();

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
                String url = r.getUrl().toString();
                if (url.startsWith(CardHtml.PLAY_URL)) {
                    try { play(Integer.parseInt(url.substring(CardHtml.PLAY_URL.length())), false); } catch (NumberFormatException ignored) { }
                }
                return true;   // links in a card must not navigate away from it
            }

            /** Pictures and other files a card refers to come from AnkiDroid's media folder. */
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (!Media.HOST.equals(r.getUrl().getHost())) return null;
                String name = r.getUrl().getLastPathSegment();
                File f = r.getUrl().getPathSegments().size() == 1 && prefs.media() ? Media.file(name) : null;
                try {
                    if (f != null) return new WebResourceResponse(Media.mime(name), null, new FileInputStream(f));
                } catch (java.io.IOException ignored) { }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", Collections.emptyMap(), new java.io.ByteArrayInputStream(new byte[0]));
            }

            @Override public void onPageFinished(WebView v, String url) {
                loaded = true;
                seen();   // in case the drawn-on-screen signal below never comes
            }

            /** The new card has replaced the old one; once that state is actually drawn, the card is in front of the user. */
            @Override public void onPageCommitVisible(WebView v, String url) {
                int load = loads;
                v.postVisualStateCallback(load, new WebView.VisualStateCallback() {
                    @Override public void onComplete(long id) { if (id == loads) seen(); }
                });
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
        shownAt = 0;   // the clock starts when the question is actually on screen, see seen()
        header.setText(headerText(c));
        undo.setVisibility(pending != null ? View.VISIBLE : View.GONE);
        fetchNext(c);
        render();
        sounds = CardHtml.sounds(c.question);
        play(0, true);
        buttons.removeAllViews();
        TextView show = button("Show answer", night ? 0xFF3C4043 : 0xFF202124);
        show.setOnClickListener(v -> showAnswer());
        buttons.addView(show, new LinearLayout.LayoutParams(0, -1, 1));
    }

    private void showAnswer() {
        seen();
        answerSide = true;
        render();
        List<String> front = sounds;
        sounds = CardHtml.sounds(card.answer);
        play(CardHtml.repeatedSounds(front, sounds), true);
        buttons.removeAllViews();
        String[] labels = CardHtml.labels(card.buttons);
        boolean times = prefs.showIntervals();
        boolean[] offered = prefs.answerButtons();
        boolean any = false;
        for (String label : labels) any |= offered[position(label)];
        for (int i = 0; i < labels.length; i++) {
            if (any && !offered[position(labels[i])]) continue;
            int ease = i + 1;
            String time = times && i < card.nextTimes.length ? card.nextTimes[i] : "";
            TextView b = button(time.isEmpty() ? labels[i] : labels[i] + "\n" + time, CardHtml.color(labels[i]));
            b.setOnClickListener(v -> answer(ease));
            buttons.addView(b, new LinearLayout.LayoutParams(0, -1, 1));
        }
    }

    /** Starts timing the answer, the first time the question is visible. */
    private void seen() {
        if (shownAt == 0 && !answerSide && card != null) shownAt = SystemClock.elapsedRealtime();
    }

    private void render() {
        String html = answerSide ? card.answer : card.question;
        if (web != null) {
            int load = ++loads;
            loaded = false;
            web.loadDataWithBaseURL(Media.BASE_URL, CardHtml.page(html, card.css, card.ord, night, answerSide), "text/html", "utf-8", null);
            main.postDelayed(() -> {
                if (web != null && load == loads && !loaded) {   // renderer hung: never leave a blank card
                    webViewFailed = true;
                    useFallback();
                }
            }, LOAD_TIMEOUT_MS);
        } else if (fallbackText != null) {
            fallbackText.setText(Html.fromHtml(CardHtml.clean(html), Html.FROM_HTML_MODE_COMPACT));
            ((ScrollView) fallbackText.getParent()).scrollTo(0, 0);
            seen();
        }
    }

    /** Again, Hard, Good, Easy -> 0..3. */
    private static int position(String label) {
        switch (label) {
            case "Again": return 0;
            case "Hard": return 1;
            case "Easy": return 3;
            default: return 2;
        }
    }

    /** "12 3 45  ·  Deck  ·  1 / 2": new, learning and review cards left (as AnkiDroid colors them, this card's kind underlined), then the deck and the session. */
    private CharSequence headerText(Anki.Card c) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        int[] colors = night ? new int[] {0xFF64B5F6, 0xFFE57373, 0xFF81C784} : new int[] {0xFF1565C0, 0xFFC62828, 0xFF2E7D32};
        int[] counts = c.counts.clone();
        // The numbers were read before these cards' answers reached AnkiDroid: take them off here.
        // A card graded Again stays to be learned.
        for (Anki.Card earlier : c.uncounted) {
            if (earlier == null || earlier.ease == 0 || earlier.fromDeck != c.fromDeck) continue;
            if (counts[earlier.kind] > 0) counts[earlier.kind]--;
            if (earlier.ease == 1) counts[1]++;
        }
        for (int i = 0; i < 3; i++) {
            int at = out.length();
            out.append(Integer.toString(counts[i]));
            out.setSpan(new android.text.style.ForegroundColorSpan(colors[i]), at, out.length(), 0);
            if (i == c.kind) out.setSpan(new android.text.style.UnderlineSpan(), at, out.length(), 0);
            out.append("  ");
        }
        String count = goal > 1 ? (done + 1) + " / " + goal : goal == 0 && done > 0 ? done + " done" : "";
        if (!c.deckName.isEmpty()) out.append(" ").append(c.deckName);
        if (!count.isEmpty()) out.append("  ·  ").append(count);
        return out;
    }

    /** While this card is being read, fetch the one after it, so answering shows it at once. */
    private void fetchNext(Anki.Card current) {
        upNext = null;
        upNextReady = false;
        waitingForNext = false;
        if (goal != 0 && done + 1 >= goal) { upNextReady = true; return; }   // this is the session's last card
        List<Long> deck = prefs.decks();
        Anki.Card held = pending == null ? null : pending.card;
        io.execute(() -> {
            Anki.Card next = null;
            // If it can't be fetched, the session just ends after this card.
            try { next = anki.nextCard(deck, current, held); } catch (RuntimeException ignored) { }
            Anki.Card n = next;
            main.post(() -> {
                if (root == null || !(card == current || (pending != null && pending.card == current && waitingForNext))) return;
                upNext = n;
                upNextReady = true;
                if (waitingForNext) { waitingForNext = false; busy = false; advance(); }
            });
        });
    }

    private void answer(int ease) {
        if (busy || card == null) return;
        stopSound();
        long millis = shownAt == 0 ? 0 : Math.min(SystemClock.elapsedRealtime() - shownAt, 60_000);
        Pending earlier = pending;
        card.ease = ease;
        pending = new Pending(card, ease, millis, trigger);
        held = ease == 1 ? 0 : card.fromDeck;
        listener.answered();   // the widget and notification count it straight away
        if (earlier != null) save(earlier);
        done++;
        if (upNextReady) {
            advance();
        } else {   // the next card is still on its way
            busy = true;
            waitingForNext = true;
        }
    }

    /** After an answer: on to the card fetched meanwhile, or the session is over. */
    private void advance() {
        Anki.Card next = upNext;
        if (next == null) hide(Outcome.DONE);
        else showQuestion(next);
    }

    /** Takes back the answer that hasn't gone to AnkiDroid yet and shows its card again. */
    private void undo() {
        if (pending == null || busy) return;
        Anki.Card again = pending.card;
        again.ease = 0;
        trigger = pending.trigger;
        pending = null;
        held = 0;
        listener.answered();
        removeUndoPill();
        done = Math.max(0, done - 1);
        if (root == null) {   // the session had already closed
            if (released || !Settings.canDrawOverlays(context)) return;
            attach();
        }
        stopSound();
        showQuestion(again);
    }

    /** Hands the held answer, if any, to AnkiDroid. */
    private void flush() {
        removeUndoPill();
        Pending p = pending;
        pending = null;
        if (p != null) save(p);
    }

    private void save(Pending p) {
        Runnable work = () -> {
            String error = null;
            try {
                anki.answer(p.card, p.ease, p.millis);
                if (pending == null) held = 0;
                stats.recordAnswer(p.trigger, p.millis);
            } catch (RuntimeException e) {
                error = e.getMessage() == null || e.getMessage().isEmpty() ? "Couldn't save the answer in AnkiDroid." : e.getMessage();
            }
            String problem = error;
            main.post(() -> {
                if (problem == null) {
                    listener.answered();
                } else if (root != null && status != null) {
                    status.setText(problem);
                    status.setVisibility(View.VISIBLE);
                } else {
                    Toast.makeText(context, problem, Toast.LENGTH_LONG).show();
                }
            });
        };
        try { io.execute(work); } catch (java.util.concurrent.RejectedExecutionException e) { new Thread(work).start(); }
    }

    /** A small "Undo" at the bottom of the screen for a few seconds after a session's last card. */
    private void showUndoPill() {
        removeUndoPill();
        TextView pill = new TextView(context);
        pill.setText("Undo");
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(14);
        pill.setPadding(dp(16), dp(8), dp(16), dp(8));
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(0xE6323232);
        shape.setCornerRadius(dp(24));
        pill.setBackground(shape);
        pill.setOnClickListener(v -> undo());
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, android.graphics.PixelFormat.TRANSLUCENT);
        // Top right, just under the status bar: out of the way of the home screen and whatever app is open.
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = dp(12);
        lp.y = dp(40);
        try {
            wm.addView(pill, lp);
            undoPill = pill;
            main.postDelayed(pillTimeout, UNDO_MS);
        } catch (RuntimeException e) {
            flush();
        }
    }

    private void removeUndoPill() {
        main.removeCallbacks(pillTimeout);
        if (undoPill != null) try { wm.removeViewImmediate(undoPill); } catch (RuntimeException ignored) { }
        undoPill = null;
    }

    /** Skip only works if held for SKIP_HOLD_MS; a ring fills while holding and letting go starts over. */
    @SuppressLint("ClickableViewAccessibility")
    private void armSkip() {
        long[] pressedAt = {0};
        Runnable tick = new Runnable() {
            @Override public void run() {
                long held = SystemClock.elapsedRealtime() - pressedAt[0];
                if (held >= SKIP_HOLD_MS) { hide(Outcome.SKIPPED); return; }
                ring.setProgress(held / (float) SKIP_HOLD_MS);
                main.postDelayed(this, 16);
            }
        };
        skip.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pressedAt[0] = SystemClock.elapsedRealtime();
                    ring.setProgress(0);
                    ring.setVisibility(View.VISIBLE);
                    main.post(tick);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    main.removeCallbacks(tick);
                    if (root != null) ring.setVisibility(View.GONE);
                    return true;
                default:
                    return true;
            }
        });
    }

    /** A circle that fills as Skip is held, with "Skip" in the middle. */
    private final class SkipRing extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float progress;

        SkipRing(Context c) { super(c); }

        void setProgress(float p) { progress = p; invalidate(); }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), stroke = dp(10), r = Math.min(w, h) / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(night ? 0xEE202124 : 0xEEFFFFFF);
            canvas.drawCircle(w / 2, h / 2, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(night ? 0xFF5F6368 : 0xFFDADCE0);
            canvas.drawCircle(w / 2, h / 2, r - stroke, paint);
            paint.setColor(ink);
            canvas.drawArc(stroke, stroke, w - stroke, h - stroke, -90, 360 * progress, false, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(22));
            canvas.drawText("Skip", w / 2, h / 2 - (paint.ascent() + paint.descent()) / 2, paint);
        }
    }

    // ---- audio ----

    /** Plays this side's sounds from {@code from} on, one after another. Automatic play can be cut short by the next card. */
    private void play(int from, boolean auto) {
        stopSound();
        if (from < 0 || from >= sounds.size()) return;
        File f = prefs.media() ? Media.file(sounds.get(from)) : null;
        if (f == null) {
            if (auto) play(from + 1, true);
            return;
        }
        try {
            MediaPlayer p = new MediaPlayer();
            player = p;
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            p.setDataSource(f.getPath());
            p.setOnPreparedListener(MediaPlayer::start);
            p.setOnCompletionListener(mp -> { if (player == mp && auto) play(from + 1, true); });
            p.setOnErrorListener((mp, what, extra) -> { if (player == mp) stopSound(); return true; });
            p.prepareAsync();
        } catch (Exception e) {
            stopSound();
        }
    }

    private void stopSound() {
        if (player == null) return;
        MediaPlayer p = player;
        player = null;
        try { p.release(); } catch (RuntimeException ignored) { }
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

    private static final int BAR_DP = 72;

    /** A flat answer button that fills its share of the bar. */
    private TextView button(String text, int color) {
        TextView b = new TextView(context);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setGravity(Gravity.CENTER);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x40FFFFFF), new android.graphics.drawable.ColorDrawable(color), null));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    private TextView link(String text) {
        TextView t = new TextView(context);
        t.setText(text);
        t.setTextColor(muted);
        t.setTextSize(14);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        return t;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.getResources().getDisplayMetrics());
    }
}
