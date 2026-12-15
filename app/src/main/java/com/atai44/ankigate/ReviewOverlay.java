package com.atai44.ankigate;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.view.ContextThemeWrapper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A full-screen window drawn over every app. It shows the next due AnkiDroid card and
 * stays up until the card is answered (the answer is saved in AnkiDroid), so Home and
 * Back can't get around it. If AnkiDroid can't be reached or nothing is due, the
 * phone is never blocked.
 */
final class ReviewOverlay {
    private final Context context;
    private final WindowManager wm;
    private final Anki anki;
    private final Prefs prefs;
    private final Runnable onClosed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private View root;
    private TextView header, status;
    private WebView web;
    private LinearLayout buttons;
    private Button skip;
    private boolean busy, released;
    private Anki.Card card;
    private long shownAt;
    private int done, goal;

    ReviewOverlay(Context context, Runnable onClosed) {
        this.context = new ContextThemeWrapper(context, android.R.style.Theme_Material_Light_NoActionBar);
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
            if (explain) Toast.makeText(context, "Finish setup in Anki Gate first.", Toast.LENGTH_LONG).show();
            onClosed.run();
            return;
        }
        busy = true;
        long deck = prefs.deckId();
        goal = Math.max(1, prefs.cardsPerUnlock());
        done = 0;
        io.execute(() -> {
            Anki.Card next = null;
            String problem = "Nothing is due in this deck.";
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
        wm.removeView(root);
        web.destroy();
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
        frame.setBackgroundColor(context.getColor(R.color.paper));
        frame.setFitsSystemWindows(true);

        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);
        frame.addView(col);

        header = new TextView(context);
        header.setTextColor(context.getColor(R.color.muted));
        header.setTextSize(14);
        col.addView(header);

        web = new WebView(context);
        web.getSettings().setJavaScriptEnabled(false);
        web.setBackgroundColor(context.getColor(R.color.paper));
        col.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));

        status = new TextView(context);
        status.setTextColor(context.getColor(R.color.ink));
        status.setVisibility(View.GONE);
        col.addView(status);

        buttons = new LinearLayout(context);
        col.addView(buttons, new LinearLayout.LayoutParams(-1, -2));

        skip = new Button(context, null, android.R.attr.borderlessButtonStyle);
        skip.setAllCaps(false);
        skip.setText("Hold to skip");
        skip.setTextColor(context.getColor(R.color.muted));
        skip.setOnLongClickListener(v -> { hide(); return true; });
        col.addView(skip, new LinearLayout.LayoutParams(-2, -2, 0));
        ((LinearLayout.LayoutParams) skip.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        lp.setTitle("Anki Gate review");
        root = frame;
        wm.addView(frame, lp);
    }

    private void showQuestion(Anki.Card c) {
        card = c;
        shownAt = SystemClock.elapsedRealtime();
        header.setText(goal > 1 ? "Anki review · " + (done + 1) + " of " + goal : "Anki review");
        render(c.question, c.css);
        buttons.removeAllViews();
        Button show = button("Show answer");
        show.setOnClickListener(v -> showAnswer());
        buttons.addView(show, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showAnswer() {
        render(card.answer, card.css);
        buttons.removeAllViews();
        String[] labels = CardHtml.labels(card.buttons);
        for (int i = 0; i < labels.length; i++) {
            int ease = i + 1;
            String time = i < card.nextTimes.length ? card.nextTimes[i] : "";
            Button b = button(time.isEmpty() ? labels[i] : labels[i] + "\n" + time);
            b.setOnClickListener(v -> answer(ease));
            buttons.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private void answer(int ease) {
        if (busy) return;
        busy = true;
        Anki.Card answered = card;
        long millis = Math.min(SystemClock.elapsedRealtime() - shownAt, 60_000);
        long deck = prefs.deckId();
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

    private void render(String html, String css) {
        String page = "<!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<style>body{margin:0;padding:12px;font:20px sans-serif;text-align:center;color:#202124;background:#FAFAFA}"
                + "img{max-width:100%;height:auto}</style><style>" + css + "</style></head>"
                + "<body class='card'>" + CardHtml.clean(html) + "</body></html>";
        web.loadDataWithBaseURL(null, page, "text/html", "utf-8", null);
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
