package com.atai44.ankigate;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.text.InputType;
import android.widget.EditText;
import android.widget.ImageView;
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
    private static final int[] REMIND_MINUTES = {0, 15, 30, 60, 120, 240};
    private static final String[] REMIND_LABELS = {"Off", "Every 15 min", "Every 30 min", "Every hour", "Every 2 hours", "Every 4 hours"};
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
        picker(null, CARD_COUNTS, prefs.cardsPerUnlock(), prefs::setCardsPerUnlock);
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
            long now = System.currentTimeMillis();
            if (on) new Stats(this).activeStop(now);
            else new Stats(this).activeStart(now, now - android.os.SystemClock.elapsedRealtime());
            Reminder.schedule(this);
            if (!on) {
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 2);
                GateService.start(this);
            } else {
                GateService.stop(this);
            }
            draw();
        });
        action("Try it now", () -> GateService.show(this, Trigger.MANUAL));

        label("Reminders");
        picker(REMIND_LABELS, REMIND_MINUTES, prefs.remindMinutes(), n -> { prefs.setRemindMinutes(n); Reminder.schedule(this); });
        if (prefs.remindMinutes() > 0) {
            label("Cards per reminder");
            picker(null, CARD_COUNTS, prefs.remindCards(), prefs::setRemindCards);
        }

        label("Apps and websites");
        targets();

        if (!Media.hasAccess()) {
            action("Allow pictures and audio", () -> open(
                    new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())),
                    new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)));
        } else if (!Media.available()) {
            text("Pictures and audio: this AnkiDroid keeps them where other apps can't read", 14).setTextColor(getColor(R.color.muted));
        }
        if (!Anki.refreshesAfterOutsideAnswers(anki.version())) {
            action("Update AnkiDroid (" + anki.version() + " doesn't notice outside reviews)", () -> open(
                    new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Anki.PACKAGE)),
                    new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ankidroid/Anki-Android/releases/latest"))));
        }
        if (Build.VERSION.SDK_INT >= 26 && getSystemService(AppWidgetManager.class).isRequestPinAppWidgetSupported()) {
            action("Add home screen widget", () -> getSystemService(AppWidgetManager.class)
                    .requestPinAppWidget(new ComponentName(this, ProgressWidget.class), null, null));
        }

        label("Stats");
        stats();
        Progress.refresh(this, null);
    }

    private void stats() {
        Stats stats = new Stats(this);
        long now = System.currentTimeMillis();
        text("On for " + Stats.duration(stats.activeMillis(now)), 16);
        StringBuilder by = new StringBuilder();
        for (Trigger t : Trigger.values()) {
            if (stats.answered(t) == 0) continue;
            by.append(by.length() == 0 ? "  (" : ", ").append(t.label).append(' ').append(stats.answered(t));
        }
        text(stats.answered() + " cards" + (by.length() == 0 ? "" : by + ")"), 16);
        java.text.DateFormat time = android.text.format.DateFormat.getTimeFormat(this);
        long today = stats.completedToday(now);
        if (today != 0) text("Finished today at " + time.format(new java.util.Date(today)), 16);
        long usual = stats.averageCompletionOffset(7);
        if (usual >= 0) text("Usually finished by " + time.format(new java.util.Date(Stats.dayStart(now) + usual)), 16);
    }

    /** The apps and sites that cost reviews, each removable, then buttons to add more. */
    private void targets() {
        List<Prefs.Target> list = prefs.targets();
        for (int i = 0; i < list.size(); i++) {
            int at = i;
            Prefs.Target t = list.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(Icons.of(this, t.site, t.id, t.label, this::draw));
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(32), dp(32));
            iconLp.rightMargin = dp(12);
            row.addView(icon, iconLp);
            TextView name = new TextView(this);
            name.setText(t.label + "\n" + t.modeLabel());
            name.setTextSize(16);
            name.setTextColor(getColor(R.color.ink));
            name.setPadding(0, dp(6), 0, dp(6));
            name.setOnClickListener(v -> editRule(t));   // tap a rule to change it
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(small("✕", "Remove", true, () -> { list.remove(at); prefs.setTargets(list); draw(); }));
            root.addView(row);
        }
        if (!list.isEmpty() && !WatchService.enabled(this)) {
            action("Allow Anki Jail to see the open app", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            // Android blocks this switch for apps installed from a file until it's allowed on the app's info page.
            text("If Android says \"Restricted setting\": open App info below, tap ⋮ at the top right, choose \"Allow restricted settings\", then try again.", 14)
                    .setTextColor(getColor(R.color.muted));
            action("App info", () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        }
        LinearLayout row = new LinearLayout(this);
        Button app = new Button(this);
        app.setAllCaps(false);
        app.setText("Add app");
        app.setOnClickListener(v -> pickApp());
        row.addView(app, new LinearLayout.LayoutParams(0, -2, 1));
        Button site = new Button(this);
        site.setAllCaps(false);
        site.setText("Add website");
        site.setOnClickListener(v -> pickSite());
        row.addView(site, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(row);
    }

    private void pickApp() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> apps = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        ArrayList<String[]> choices = new ArrayList<>();   // {label, package}
        for (ResolveInfo r : apps) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || pkg.equals(Anki.PACKAGE)) continue;
            choices.add(new String[] {r.loadLabel(pm).toString(), pkg});
        }
        choices.sort((a, b) -> a[0].compareToIgnoreCase(b[0]));
        ArrayAdapter<String[]> adapter = new ArrayAdapter<String[]>(this, android.R.layout.simple_list_item_1, choices) {
            @Override public View getView(int position, View convert, android.view.ViewGroup parent) {
                TextView v = (TextView) super.getView(position, convert, parent);
                String[] choice = getItem(position);
                v.setText(choice[0]);
                android.graphics.drawable.Drawable icon = Icons.of(MainActivity.this, false, choice[1], choice[0], null);
                icon.setBounds(0, 0, dp(32), dp(32));
                v.setCompoundDrawablesRelative(icon, null, null, null);
                v.setCompoundDrawablePadding(dp(16));
                return v;
            }
        };
        new AlertDialog.Builder(this).setTitle("App")
                .setAdapter(adapter, (d, which) -> editRule(new Prefs.Target(false, choices.get(which)[1], choices.get(which)[0], 15, 1)))
                .show();
    }

    private void pickSite() {
        EditText input = new EditText(this);
        input.setHint("youtube.com");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("Website").setView(input)
                .setPositiveButton("Next", (d, w) -> {
                    String domain = WatchService.domain(input.getText().toString());
                    if (!domain.isEmpty()) editRule(new Prefs.Target(true, domain, domain, 15, 1));
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Asks when to review and how many cards, for a new rule or an existing one. */
    private void editRule(Prefs.Target t) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), 0);
        Spinner mode = new Spinner(this);
        mode.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[] {"Every few minutes", "Every tap", "Until reviews are done"}));
        mode.setSelection(t.mode == Prefs.Target.EVERY_TAP ? 1 : t.mode == Prefs.Target.UNTIL_DONE ? 2 : 0);
        form.addView(mode);
        EditText minutes = number(form, "Minutes between reviews", t.mode > 0 ? t.mode : 15);
        EditText cards = number(form, "Cards per review", t.cards);
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                // Greyed out where it doesn't apply: only the timed mode has minutes, and "until done" takes every card.
                enable(minutes, pos == 0);
                enable(cards, pos != 2);
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        new AlertDialog.Builder(this).setTitle(t.label).setView(form)
                .setPositiveButton("Save", (d, w) -> {
                    int pos = mode.getSelectedItemPosition();
                    int m = pos == 1 ? Prefs.Target.EVERY_TAP : pos == 2 ? Prefs.Target.UNTIL_DONE : Math.max(1, parse(minutes, 15));
                    List<Prefs.Target> list = prefs.targets();
                    Prefs.Target saved = new Prefs.Target(t.site, t.id, t.label, m, parse(cards, 1));
                    boolean replaced = false;
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).site == t.site && list.get(i).id.equals(t.id)) { list.set(i, saved); replaced = true; }
                    }
                    if (!replaced) list.add(saved);
                    prefs.setTargets(list);
                    draw();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private EditText number(LinearLayout form, String label, int value) {
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextSize(13);
        caption.setPadding(0, dp(12), 0, 0);
        form.addView(caption);
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setText(Integer.toString(value));
        input.setTag(caption);
        form.addView(input);
        return input;
    }

    private static void enable(EditText input, boolean on) {
        input.setEnabled(on);
        input.setAlpha(on ? 1f : 0.38f);
        ((View) input.getTag()).setAlpha(on ? 1f : 0.38f);
    }

    private static int parse(EditText input, int fallback) {
        try {
            return Math.min(999, Math.max(1, Integer.parseInt(input.getText().toString().trim())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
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

    /** A drop-down of numbers (shown through {@code labels} if given) that saves the chosen one. */
    private void picker(String[] labels, int[] values, int current, java.util.function.IntConsumer save) {
        ArrayList<String> shown = new ArrayList<>();
        for (int i = 0; i < values.length; i++) shown.add(labels == null ? Integer.toString(values[i]) : labels[i]);
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, shown));
        int[] chosen = {values[0]};   // a spinner starts on its first entry
        for (int i = 0; i < values.length; i++) if (values[i] == current) { s.setSelection(i); chosen[0] = current; }
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (values[pos] == chosen[0]) return;
                chosen[0] = values[pos];
                save.accept(values[pos]);
                if (labels != null) draw();   // choosing one of these changes what else is shown
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        root.addView(s);
    }

    /** A permission was revoked: stop the listener so it can't fail silently. */
    private void disableIfOn() {
        if (prefs.enabled()) {
            prefs.setEnabled(false);
            new Stats(this).activeStop(System.currentTimeMillis());
            Reminder.schedule(this);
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
