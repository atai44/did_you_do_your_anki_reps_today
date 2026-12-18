package com.atai44.ankigate;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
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
    private Anki anki;
    private Prefs prefs;
    private LinearLayout root;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        anki = new Anki(this);
        prefs = new Prefs(this);
    }

    /** Light or dark as chosen in Appearance, whatever the phone is set to. */
    @Override protected void attachBaseContext(android.content.Context base) {
        int theme = new Prefs(base).theme();
        if (theme != Prefs.SYSTEM) {
            android.content.res.Configuration c = new android.content.res.Configuration(base.getResources().getConfiguration());
            c.uiMode = (c.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    | (theme == Prefs.DARK ? android.content.res.Configuration.UI_MODE_NIGHT_YES : android.content.res.Configuration.UI_MODE_NIGHT_NO);
            base = base.createConfigurationContext(c);
        }
        super.attachBaseContext(base);
    }

    @Override protected void onResume() {
        super.onResume();
        draw();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        draw();
    }

    private ScrollView scroll;
    /** Space at the sides of the screen, in dp. Section bands reach across it. */
    private static final int PAD = 20;
    /** Days shown in the Stats pictures; 0 = everything. */
    private int range = 7;
    private final android.os.Handler clock = new android.os.Handler(android.os.Looper.getMainLooper());

    private void draw() {
        int scrolled = scroll == null ? 0 : scroll.getScrollY();   // redrawing shouldn't jump back to the top
        scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.setBackgroundColor(getColor(R.color.paper));
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(PAD), dp(PAD), dp(PAD), dp(PAD));
        scroll.addView(root);
        setContentView(scroll);
        scroll.post(() -> scroll.scrollTo(0, scrolled));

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

        deckPriority(decks);
        targets();

        header("Cards");
        toggle("Show intervals", prefs.showIntervals(), prefs::setShowIntervals);
        String[] grades = {"Again", "Hard", "Good", "Easy"};
        boolean[] offered = prefs.answerButtons();
        StringBuilder shown = new StringBuilder();
        for (int i = 0; i < 4; i++) if (offered[i]) shown.append(shown.length() == 0 ? "" : ", ").append(grades[i]);
        row("Answer buttons", shown.toString(), null, () -> {
            boolean[] choice = prefs.answerButtons();
            AlertDialog picker = new AlertDialog.Builder(this).setTitle("Answer buttons")
                    .setMultiChoiceItems(grades, choice, (d, which, on) -> {
                        choice[which] = on;
                        boolean any = choice[0] || choice[1] || choice[2] || choice[3];
                        ((AlertDialog) d).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(any);
                    })
                    .setPositiveButton("Save", (d, w) -> { prefs.setAnswerButtons(choice); draw(); })
                    .setNegativeButton("Cancel", null)
                    .show();
        });
        toggle("Exclude new cards", prefs.excludeNew(), on -> { prefs.setExcludeNew(on); Progress.refresh(this, null); });
        media();
        if (!Anki.refreshesAfterOutsideAnswers(anki.version())) {
            action("Update AnkiDroid (" + anki.version() + " doesn't notice outside reviews)", () -> open(
                    new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Anki.PACKAGE)),
                    new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ankidroid/Anki-Android/releases/latest"))));
        }
        appearance();
        stats();
        turnOffLog();

        // Last, below the log of earlier reasons, so turning it off means scrolling past them.
        if (prefs.enabled()) {
            action("Turn off", () -> askWhy("Turn off", reason -> {
                new Stats(this).recordTurnOff(System.currentTimeMillis(), "Turned off: " + reason);
                setEnabled(false);
            }));
            // Android may have stopped the service while nothing was due; opening the app brings it back.
            if (GateService.instance == null) GateService.start(this);
        }
        else action("Turn on", () -> setEnabled(true));
        Progress.refresh(this, null);
    }

    @Override protected void onPause() {
        super.onPause();
        clock.removeCallbacksAndMessages(null);
    }

    private void setEnabled(boolean on) {
        prefs.setEnabled(on);
        long now = System.currentTimeMillis();
        if (on) new Stats(this).activeStart(now, now - android.os.SystemClock.elapsedRealtime());
        else new Stats(this).activeStop(now);
        Reminder.schedule(this);
        if (on) {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 2);
            GateService.start(this);
        } else {
            GateService.stop(this);
        }
        draw();
    }

    /** Turning off, or removing an app or website, needs a typed reason, which is kept and shown above the Turn off button from then on. */
    private void askWhy(String confirmLabel, java.util.function.Consumer<String> then) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Why?").setView(box)
                .setPositiveButton(confirmLabel, (d, w) -> then.accept(input.getText().toString().trim()))
                .setNegativeButton("Cancel", null)
                .show();
        Button confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        confirm.setEnabled(false);
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) { confirm.setEnabled(s.toString().trim().length() > 0); }
        });
    }

    private void turnOffLog() {
        List<String[]> log = new Stats(this).turnOffs();
        if (log.isEmpty()) return;
        header("Turned off or removed");
        java.text.DateFormat when = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT);
        for (int i = log.size() - 1; i >= 0; i--) {   // newest first
            text(when.format(new java.util.Date(Long.parseLong(log.get(i)[0]))) + "\n" + log.get(i)[1], 16);
        }
    }

    /** Pictures and audio come straight from AnkiDroid's media folder, which only some AnkiDroid installs let other apps read. */
    private void media() {
        boolean on = prefs.media() && Media.hasAccess();
        toggle("Pictures and audio", on, checked -> {
            prefs.setMedia(checked);
            if (checked && !Media.hasAccess()) {
                open(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())),
                        new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } else {
                draw();
            }
        });
        if (on && !Media.available()) {
            text("Anki Jail can't find AnkiDroid's media folder (" + Media.dir() + "). AnkiDroid from the Play Store keeps its "
                    + "media in a private folder no other app can read, so cards show without pictures or sound. The \"full\" "
                    + "AnkiDroid from its GitHub releases page keeps it in the shared folder above; check AnkiDroid > Settings > "
                    + "Advanced > AnkiDroid directory.", 14).setTextColor(getColor(R.color.muted));
        }
    }

    private void toggle(String label, boolean on, java.util.function.Consumer<Boolean> save) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(16);
        s.setTextColor(getColor(R.color.ink));
        s.setPadding(0, dp(8), 0, dp(8));
        s.setChecked(on);
        int[][] states = {{android.R.attr.state_checked}, {}};
        int highlight = Prefs.highlight(this);
        s.setThumbTintList(new android.content.res.ColorStateList(states, new int[] {highlight, Prefs.night(this) ? 0xFFBDBDBD : 0xFFECECEC}));
        s.setTrackTintList(new android.content.res.ColorStateList(states, new int[] {highlight & 0x80FFFFFF, getColor(R.color.muted) & 0x80FFFFFF}));
        s.setOnCheckedChangeListener((b, checked) -> save.accept(checked));
        root.addView(s);
    }

    private void stats() {
        Stats stats = new Stats(this);
        long now = System.currentTimeMillis();
        String[] names = {"Week", "Month", "All"};
        int[] spans = {7, 30, 0};
        View[] choices = new View[3];
        for (int i = 0; i < 3; i++) {
            int span = spans[i];
            Button b = small(names[i], names[i], true, () -> { range = span; draw(); });
            b.setAllCaps(false);
            b.setTextColor(getColor(range == span ? R.color.ink : R.color.muted));
            b.setTypeface(range == span ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
            choices[i] = b;
        }
        header("Stats", choices);

        TextView on = text("", 22);
        on.setPadding(0, dp(8), 0, 0);
        on.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        on.setFontFeatureSettings("tnum");   // digits of equal width, so it doesn't jiggle as it counts
        clock.removeCallbacksAndMessages(null);
        clock.post(new Runnable() {
            @Override public void run() {
                on.setText(Stats.clock(stats.activeMillis(System.currentTimeMillis())));
                if (prefs.enabled()) clock.postDelayed(this, 1000);
            }
        });

        TextView where = text("in Anki Jail", 22);
        where.setTypeface(on.getTypeface());
        where.setPadding(0, 0, 0, dp(4));

        // The days in range, oldest first, ending today.
        java.util.TreeMap<String, int[]> daily = stats.daily();
        int span = span(now, daily.isEmpty() ? null : daily.firstKey());
        List<int[]> days = new ArrayList<>();
        int[] sums = new int[Trigger.values().length];
        for (int back = span - 1; back >= 0; back--) {
            int[] day = daily.get(Stats.dayKey(now, back));
            if (day == null) day = new int[sums.length];
            for (int i = 0; i < sums.length; i++) sums[i] += day[i];
            days.add(day);
        }
        String first = Stats.dayKey(now, span - 1);
        long before = stats.beforeDaily();
        for (java.util.Map.Entry<String, int[]> e : daily.headMap(first).entrySet()) for (int n : e.getValue()) before += n;
        java.text.DateFormat date = android.text.format.DateFormat.getMediumDateFormat(this);
        int reviews = 0;
        for (int n : sums) reviews += n;
        double perDay = reviews / (double) span;
        // Every answer counts, so a card answered twice is two reviews.
        caption("Reviews  ·  " + (perDay >= 10 || perDay == Math.rint(perDay) ? Long.toString(Math.round(perDay)) : String.format(java.util.Locale.US, "%.1f", perDay)) + "/day");
        root.addView(new Charts.Cards(this, days, before, date.format(new java.util.Date(now - (span - 1) * 86_400_000L)), "Today"),
                new LinearLayout.LayoutParams(-1, dp(170)));
        android.text.SpannableStringBuilder legend = new android.text.SpannableStringBuilder();
        for (Trigger t : Trigger.values()) {
            if (sums[t.ordinal()] == 0) continue;
            if (legend.length() > 0) legend.append("    ");
            int at = legend.length();
            legend.append("●");
            legend.setSpan(new android.text.style.ForegroundColorSpan(Charts.COLORS[t.ordinal() % Charts.COLORS.length]), at, at + 1, 0);
            legend.append(' ').append(t.label);
        }
        if (legend.length() > 0) {
            TextView key = text("", 13);
            key.setText(legend);
            key.setTextColor(getColor(R.color.muted));
        }

        java.util.TreeMap<String, Long> completions = stats.completions();
        int finishSpan = span(now, completions.isEmpty() ? null : completions.firstKey());
        List<Long> finished = new ArrayList<>(completions.tailMap(Stats.dayKey(now, finishSpan - 1)).values());
        caption("Finished  ·  " + finished.size() + "/" + finishSpan + (finishSpan == 1 ? " day" : " days"));
        if (finished.isEmpty()) {
            text("No finished days yet", 15).setTextColor(getColor(R.color.muted));
        } else {
            root.addView(new Charts.Finish(this, Charts.hours(finished)), new LinearLayout.LayoutParams(-1, dp(120)));
        }
    }

    /**
     * How many days, ending today, the chosen range covers for something first recorded on
     * {@code firstDay}: the week or month, or less if there isn't that much history yet.
     */
    private int span(long now, String firstDay) {
        int recorded = 1;
        if (firstDay != null) while (recorded < 3650 && Stats.dayKey(now, recorded - 1).compareTo(firstDay) > 0) recorded++;
        return range == 0 ? recorded : Math.min(range, recorded);
    }

    /** A small title above one thing inside a section. */
    private void caption(String value) {
        TextView v = text(value, 13);
        v.setTextColor(getColor(R.color.muted));
        v.setPadding(0, dp(14), 0, dp(2));
    }

    /** The apps and sites that cost reviews, each removable, then buttons to add more. */
    private void targets() {
        List<Prefs.Target> list = prefs.targets();
        header("Rules", small("+ App", "Add app", true, this::pickApp), small("+ Website", "Add website", true, this::pickSite));
        int unlock = prefs.cardsPerUnlock();
        rule(glyph(android.R.drawable.ic_lock_idle_lock), "Unlock", unlock + (unlock == 1 ? " card" : " cards"),
                () -> editCards("Unlock", "Cards per unlock", prefs.cardsPerUnlock(), prefs::setCardsPerUnlock), null);
        int every = prefs.remindMinutes(), remind = prefs.remindCards();
        rule(glyph(android.R.drawable.ic_popup_reminder), "Reminder",
                every <= 0 ? "off" : remind + (remind == 1 ? " card" : " cards") + " every " + every + " min", this::editReminder, null);
        int widget = prefs.widgetCards();
        rule(glyph(android.R.drawable.ic_menu_agenda), "Widget tap", widget + (widget == 1 ? " card" : " cards"),
                () -> editCards("Widget tap", "Cards per tap", prefs.widgetCards(), prefs::setWidgetCards), null);
        for (int i = 0; i < list.size(); i++) {
            int at = i;
            Prefs.Target t = list.get(i);
            rule(Icons.of(this, t.site, t.id, t.label, this::draw), t.label, t.modeLabel(), () -> editRule(t), () -> askWhy("Remove", reason -> {
                new Stats(this).recordTurnOff(System.currentTimeMillis(), "Removed " + t.label + " (" + t.modeLabel() + "): " + reason);
                list.remove(at);
                prefs.setTargets(list);
                draw();
            }));
        }
        if (!list.isEmpty() && !WatchService.enabled(this)) {
            action("Allow blocking", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            // Android blocks this switch for apps installed from a file until it's allowed on the app's info page.
            text("If Android says \"Restricted setting\": close that message, then open the phone's Settings > Apps > Anki Jail, "
                    + "tap ⋮ at the top right and choose \"Allow restricted settings\".", 14)
                    .setTextColor(getColor(R.color.muted));
        }
    }

    /** A section title, with the section's buttons on the same line. */
    private void header(String name, View... buttons) {
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(dp(48));
        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(20);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(getColor(R.color.ink));
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        for (View b : buttons) head.addView(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        root.addView(head, lp);
    }

    /** One rule: what sets it off and how many cards it costs. Tap to change it. */
    private void rule(android.graphics.drawable.Drawable picture, String name, String what, Runnable edit, Runnable remove) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setOnClickListener(v -> edit.run());
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(picture);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        iconLp.rightMargin = dp(12);
        row.addView(icon, iconLp);
        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(16);
        title.setTextColor(getColor(R.color.ink));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView detail = new TextView(this);
        detail.setText(what);
        detail.setTextSize(14);
        detail.setTextColor(getColor(R.color.muted));
        detail.setPadding(dp(8), 0, 0, 0);
        row.addView(detail);
        Button x = small("✕", "Remove", remove != null, remove == null ? () -> { } : remove);
        if (remove == null) x.setVisibility(View.INVISIBLE);   // keeps the columns lined up
        row.addView(x);
        root.addView(row);
    }

    private android.graphics.drawable.Drawable glyph(int res) {
        android.graphics.drawable.Drawable d = getDrawable(res).mutate();
        d.setTint(getColor(R.color.muted));
        return d;
    }

    private void editCards(String title, String label, int current, java.util.function.IntConsumer save) {
        LinearLayout form = form();
        EditText cards = number(form, label, Integer.toString(current), false);
        new AlertDialog.Builder(this).setTitle(title).setView(form)
                .setPositiveButton("Save", (d, w) -> { save.accept(Math.max(1, parse(cards, 1))); draw(); })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void editReminder() {
        LinearLayout form = form();
        Spinner mode = new Spinner(this);
        mode.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[] {"Regular intervals", "Off"}));
        mode.setSelection(prefs.remindMinutes() > 0 ? 0 : 1);
        form.addView(mode);
        EditText minutes = number(form, "Minutes between reminders", Integer.toString(prefs.remindMinutes() > 0 ? prefs.remindMinutes() : 30), false);
        EditText cards = number(form, "Cards per reminder", Integer.toString(prefs.remindCards()), false);
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                enable(minutes, pos == 0);
                enable(cards, pos == 0);
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        new AlertDialog.Builder(this).setTitle("Reminder").setView(form)
                .setPositiveButton("Save", (d, w) -> {
                    prefs.setRemindMinutes(mode.getSelectedItemPosition() == 1 ? 0 : Math.min(1440, Math.max(1, parse(minutes, 30))));
                    prefs.setRemindCards(Math.max(1, parse(cards, 1)));
                    Reminder.schedule(this);
                    draw();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private LinearLayout form() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), 0);
        return form;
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
                new String[] {"Regular intervals", "Every tap", "Until reviews are done"}));
        mode.setSelection(t.mode == Prefs.Target.EVERY_TAP ? 1 : t.mode == Prefs.Target.UNTIL_DONE ? 2 : 0);
        form.addView(mode);
        EditText minutes = number(form, "Minutes between reviews", Prefs.Target.minutes(t.mode > 0 ? t.mode : 15), true);
        EditText cards = number(form, "Cards per review", Integer.toString(t.cards), false);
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
                    double m = pos == 1 ? Prefs.Target.EVERY_TAP : pos == 2 ? Prefs.Target.UNTIL_DONE : minutes(minutes);
                    List<Prefs.Target> list = prefs.targets();
                    Prefs.Target saved = new Prefs.Target(t.site, t.id, t.label, m, Math.max(1, parse(cards, 1)));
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

    private EditText number(LinearLayout form, String label, String value, boolean fractions) {
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextSize(13);
        caption.setPadding(0, dp(12), 0, 0);
        form.addView(caption);
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | (fractions ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        input.setSingleLine(true);
        input.setText(value);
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

    /** Minutes typed for a rule: fractions allowed (0.5 = thirty seconds), at least six seconds. */
    private static double minutes(EditText input) {
        try {
            double m = Double.parseDouble(input.getText().toString().trim().replace(',', '.'));
            return Double.isNaN(m) ? 15 : Math.min(1440, Math.max(0.1, m));
        } catch (NumberFormatException e) {
            return 15;
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    /** Decks in priority order, each with up / down / remove, then a picker to add another. */
    private void deckPriority(List<Anki.Deck> all) {
        List<Long> order = prefs.decks();
        ArrayList<Anki.Deck> addable = new ArrayList<>();
        for (Anki.Deck d : all) if (!order.contains(d.id)) addable.add(d);
        header("Decks", small("+ Deck", "Add deck", !addable.isEmpty(), () ->
                new AlertDialog.Builder(this).setTitle("Deck")
                        .setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, addable),
                                (d, which) -> { order.add(addable.get(which).id); prefs.setDecks(order); draw(); })
                        .show()));
        if (order.isEmpty()) text("Current AnkiDroid deck", 16).setTextColor(getColor(R.color.muted));
        for (int i = 0; i < order.size(); i++) {
            int at = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            long id = order.get(i);
            int chosen = prefs.deckColor(id);
            int shown = chosen != 0 ? chosen : Progress.COLORS[i % Progress.COLORS.length];
            View swatch = dot(shown, 22);
            swatch.setContentDescription("Color");
            swatch.setOnClickListener(v -> pickColor(id, shown));   // its color in the progress bar
            LinearLayout.LayoutParams swatchLp = new LinearLayout.LayoutParams(dp(22), dp(22));
            swatchLp.rightMargin = dp(12);
            row.addView(swatch, swatchLp);
            TextView name = new TextView(this);
            name.setText(deckName(all, id));
            name.setTextSize(16);
            name.setTextColor(getColor(R.color.ink));
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(small("↑", "Move up", i > 0, () -> move(order, at, at - 1)));
            row.addView(small("↓", "Move down", i < order.size() - 1, () -> move(order, at, at + 1)));
            row.addView(small("✕", "Remove", true, () -> { order.remove(at); prefs.setDecks(order); draw(); }));
            root.addView(row);
        }
    }

    private View dot(int color, int sizeDp) {
        View v = new View(this);
        android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(color);
        v.setBackground(circle);
        v.setMinimumWidth(dp(sizeDp));
        v.setMinimumHeight(dp(sizeDp));
        return v;
    }

    /** Choose the deck's color in the progress bar. */
    private void pickColor(long deckId, int current) {
        ColorPicker.show(this, "Color", current, color -> { prefs.setDeckColor(deckId, color); draw(); },
                () -> { prefs.setDeckColor(deckId, 0); draw(); });
    }

    /** Light or dark, and the highlight color. */
    private void appearance() {
        header("Appearance");
        String[] themes = {"System", "Light", "Dark"};
        row("Theme", themes[prefs.theme()], null, () -> new AlertDialog.Builder(this).setTitle("Theme")
                .setSingleChoiceItems(themes, prefs.theme(), (d, which) -> {
                    d.dismiss();
                    prefs.setTheme(which);
                    if (prefs.enabled()) {   // the review screen takes its look when the service starts
                        GateService.stop(this);
                        GateService.start(this);
                    }
                    Progress.refresh(this, null);
                    recreate();
                }).show());
        int highlight = Prefs.highlight(this);
        row("Highlight color", null, dot(highlight, 22), () -> ColorPicker.show(this, "Highlight color", highlight,
                color -> { prefs.setHighlight(color); draw(); }, () -> { prefs.setHighlight(0); draw(); }));
    }

    /** A setting on one line: its name, and its value as words or a color dot. Tap to change it. */
    private void row(String name, String value, View swatch, Runnable edit) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setOnClickListener(v -> edit.run());
        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(16);
        title.setTextColor(getColor(R.color.ink));
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (value != null) {
            TextView detail = new TextView(this);
            detail.setText(value);
            detail.setTextSize(14);
            detail.setTextColor(getColor(R.color.muted));
            row.addView(detail);
        }
        if (swatch != null) row.addView(swatch, new LinearLayout.LayoutParams(dp(22), dp(22)));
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

    private Button action(String label, Runnable r) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setOnClickListener(v -> r.run());
        root.addView(b);
        return b;
    }
}
