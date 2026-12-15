package com.atai44.ankigate;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Settings: grant what's needed, order the decks, turn the gate on or off. */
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

        text("Anki Jail", 26);

        // Each step returns early so only the next thing to do is shown.
        if (!anki.installed()) {
            action("Install AnkiDroid", () -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Anki.PACKAGE)),
                    new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + Anki.PACKAGE))));
            disableIfOn();
            return;
        }
        if (!anki.hasPermission()) {
            action("Allow AnkiDroid access", () -> requestPermissions(new String[] {Anki.PERMISSION}, 1));
            disableIfOn();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            action("Allow display over other apps", () -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
            disableIfOn();
            return;
        }
        List<Anki.Deck> decks;
        try {
            decks = anki.decks();
        } catch (RuntimeException e) {
            text("Can't reach AnkiDroid", 17);
            action("Open AnkiDroid", () -> {
                Intent i = getPackageManager().getLaunchIntentForPackage(Anki.PACKAGE);
                if (i != null) startActivity(i);
            });
            return;
        }

        label("Decks");
        deckPriority(decks);
        label("Cards per unlock");
        countPicker();
        Switch times = new Switch(this);
        times.setText("Show intervals");
        times.setTextSize(16);
        times.setTextColor(getColor(R.color.ink));
        times.setPadding(0, pad / 2, 0, pad / 2);
        times.setChecked(prefs.showIntervals());
        times.setOnCheckedChangeListener((b, on) -> prefs.setShowIntervals(on));
        root.addView(times);

        boolean on = prefs.enabled();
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
    }

    /** Decks in priority order, each with up / down / remove, then a picker to add another. */
    private void deckPriority(List<Anki.Deck> all) {
        List<Long> order = prefs.decks();
        if (order.isEmpty()) text("Current AnkiDroid deck", 16).setTextColor(getColor(R.color.muted));
        for (int i = 0; i < order.size(); i++) {
            int at = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            name.setText((i + 1) + ". " + deckName(all, order.get(i)));
            name.setTextSize(16);
            name.setTextColor(getColor(R.color.ink));
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(small("↑", "Move up", i > 0, () -> move(order, at, at - 1)));
            row.addView(small("↓", "Move down", i < order.size() - 1, () -> move(order, at, at + 1)));
            row.addView(small("✕", "Remove", true, () -> { order.remove(at); prefs.setDecks(order); draw(); }));
            root.addView(row);
        }
        ArrayList<Anki.Deck> addable = new ArrayList<>();
        for (Anki.Deck d : all) if (!order.contains(d.id)) addable.add(d);
        if (addable.isEmpty()) return;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Spinner picker = new Spinner(this);
        picker.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, addable));
        row.addView(picker, new LinearLayout.LayoutParams(0, -2, 1));
        Button add = new Button(this);
        add.setAllCaps(false);
        add.setText("Add");
        add.setOnClickListener(v -> {
            Anki.Deck d = (Anki.Deck) picker.getSelectedItem();
            if (d != null) { order.add(d.id); prefs.setDecks(order); draw(); }
        });
        row.addView(add);
        root.addView(row);
    }

    private void move(List<Long> order, int from, int to) {
        order.add(to, order.remove(from));
        prefs.setDecks(order);
        draw();
    }

    private static String deckName(List<Anki.Deck> all, long id) {
        for (Anki.Deck d : all) if (d.id == id) return d.name;
        return "(deleted deck)";
    }

    private Button small(String label, String description, boolean enabled, Runnable r) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(label);
        b.setContentDescription(description);
        b.setEnabled(enabled);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(v -> r.run());
        return b;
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
