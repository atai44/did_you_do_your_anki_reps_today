package com.atai44.ankigate;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Settings: grant what's needed, pick a deck, turn the gate on or off. */
public class MainActivity extends Activity {
    private static final int[] CARD_COUNTS = {1, 3, 5, 10};
    private Anki anki;
    private Prefs prefs;
    private LinearLayout root;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        anki = new Anki(this);
        prefs = new Prefs(this);
    }

    @Override protected void onResume() {
        super.onResume();
        draw();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        draw();
    }

    private void draw() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.setBackgroundColor(getColor(R.color.paper));
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        text("Anki Gate", 26);
        text("Answer an AnkiDroid card every time you unlock your phone.", 15).setTextColor(getColor(R.color.muted));

        // Each step returns early so only the next thing to do is shown.
        if (!anki.installed()) {
            text("Install AnkiDroid first.", 17);
            action("Get AnkiDroid", () -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Anki.PACKAGE)),
                    new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + Anki.PACKAGE))));
            disableIfOn();
            return;
        }
        if (!anki.hasPermission()) {
            text("Allow Anki Gate to read and answer your AnkiDroid cards.", 17);
            action("Allow AnkiDroid access", () -> requestPermissions(new String[] {Anki.PERMISSION}, 1));
            disableIfOn();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            text("Allow Anki Gate to display over other apps so the card can appear when you unlock.", 17);
            action("Open setting", () -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
            disableIfOn();
            return;
        }
        List<Anki.Deck> decks;
        try {
            decks = anki.decks();
        } catch (RuntimeException e) {
            text("Couldn't reach AnkiDroid. Open AnkiDroid once to finish its setup, then come back.", 17);
            action("Open AnkiDroid", () -> {
                Intent i = getPackageManager().getLaunchIntentForPackage(Anki.PACKAGE);
                if (i != null) startActivity(i);
            });
            return;
        }

        label("Deck");
        deckPicker(decks);
        label("Cards per unlock");
        countPicker();

        boolean on = prefs.enabled();
        text(on ? "On — a card appears each time you unlock." : "Off", 17).setPadding(0, pad, 0, pad / 2);
        action(on ? "Turn off" : "Turn on", () -> {
            prefs.setEnabled(!on);
            if (!on) {
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 2);
                GateService.start(this);
            } else {
                GateService.stop(this);
            }
            draw();
        });
        action("Try it now", () -> GateService.showNow(this));
        text("Nothing due? Your phone unlocks normally. Can't reach AnkiDroid? It never blocks you.", 13)
                .setTextColor(getColor(R.color.muted));
    }

    private void deckPicker(List<Anki.Deck> decks) {
        ArrayList<Anki.Deck> items = new ArrayList<>();
        items.add(new Anki.Deck(0, "Current AnkiDroid deck"));
        items.addAll(decks);
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
        for (int i = 0; i < items.size(); i++) if (items.get(i).id == prefs.deckId()) s.setSelection(i);
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { prefs.setDeckId(items.get(pos).id); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        root.addView(s);
    }

    private void countPicker() {
        ArrayList<String> labels = new ArrayList<>();
        for (int n : CARD_COUNTS) labels.add(Integer.toString(n));
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        for (int i = 0; i < CARD_COUNTS.length; i++) if (CARD_COUNTS[i] == prefs.cardsPerUnlock()) s.setSelection(i);
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { prefs.setCardsPerUnlock(CARD_COUNTS[pos]); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        root.addView(s);
    }

    /** A permission was revoked: stop the listener so it can't fail silently. */
    private void disableIfOn() {
        if (prefs.enabled()) {
            prefs.setEnabled(false);
            GateService.stop(this);
        }
    }

    private void open(Intent first, Intent fallback) {
        try { startActivity(first); } catch (RuntimeException e) { startActivity(fallback); }
    }

    private TextView text(String value, float size) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(getColor(R.color.ink));
        v.setPadding(0, 8, 0, 8);
        root.addView(v);
        return v;
    }

    private void label(String value) {
        text(value, 13).setTextColor(getColor(R.color.muted));
    }

    private void action(String label, Runnable r) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setOnClickListener(v -> r.run());
        root.addView(b);
    }
}
