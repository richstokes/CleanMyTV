package com.cleanmytv.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

public final class HomeActivity extends Activity {
    private static final int PER_ROW = 4;
    private static final int MAX_TILES = 2 * PER_ROW;
    private static final int UNINSTALL = 1;
    private static final int SOLID = 0xE60A0C16, SEE_THROUGH = 0x400A0C16;
    /** Sent by HomeService when Home is held. */
    static final String OPTIONS = "com.cleanmytv.launcher.OPTIONS";

    private float dp;
    private FrameLayout root;
    private Backdrop sky;
    private LinearLayout tiles;
    private LinearLayout bar;
    private LinearLayout clock;
    // Pages on top of the home screen, and what had focus before each one opened
    private final List<View> overlays = new ArrayList<>();
    private final List<View> returnFocus = new ArrayList<>();
    private final List<Runnable> onClose = new ArrayList<>(); // may hold nulls
    private boolean resumed;
    private boolean wantOptions; // asked for before the screen was ready
    private String shown = "";
    private final List<Tile> home = new ArrayList<>();
    private Tile plus; // null when the home screen is full
    private TextView hint;
    private String placing; // app from the all apps list that's waiting for a tile
    // While a tile is being moved: the tile, the order to go back to, and where each slot is
    private Tile moving;
    private List<Tile> before;
    private int[] slotX, slotY;

    // A random background changes as the TV goes to sleep, so the new one is there when it wakes
    private final BroadcastReceiver asleep = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            Backdrop.roll(c);
            sky.show(Backdrop.saved(c));
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        dp = getResources().getDisplayMetrics().density;

        root = new FrameLayout(this);
        root.setClipChildren(false);
        setContentView(root);

        Backdrop.roll(this);
        sky = new Backdrop(this, 1);
        root.addView(sky, new FrameLayout.LayoutParams(-1, -1));
        registerReceiver(asleep, new IntentFilter(Intent.ACTION_SCREEN_OFF));

        // Darkens the backdrop, most of all behind the tiles. Covering the backdrop's surface also
        // stops Android cutting off views that move over it (see ClockDream)
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x40030309, 0x6F030309, 0xB8030309}));
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        tiles = column();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = px(70);
        root.addView(tiles, lp);

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout buttons = new LinearLayout(this);
        buttons.addView(button(R.drawable.ic_inputs, "Inputs", this::showInputs));
        buttons.addView(button(R.drawable.ic_apps, "All apps", this::showApps));
        View settings = button(R.drawable.ic_settings, "Settings",
                () -> open(this, new Intent(Settings.ACTION_SETTINGS)));
        settings.setOnLongClickListener(v -> {
            showOptions();
            return true;
        });
        buttons.addView(settings);
        bar.addView(buttons);
        lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        lp.topMargin = px(30);
        lp.rightMargin = px(70);
        root.addView(bar, lp);

        clock = column();
        TextClock time = new TextClock(this);
        time.setFormat12Hour("h:mm");
        time.setFormat24Hour("H:mm");
        time.setTextColor(Color.WHITE);
        time.setTextSize(68);
        time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        time.setLetterSpacing(-0.015f);
        time.setIncludeFontPadding(false);
        clock.addView(time);
        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE, MMMM d");
        date.setFormat24Hour("EEEE, MMMM d");
        date.setTextColor(0xB8FFFFFF);
        date.setTextSize(17);
        clock.addView(date);
        lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.topMargin = px(28);
        lp.leftMargin = px(70);
        root.addView(clock, lp);

        hint = new TextView(this);
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(21);
        hint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hint.setVisibility(View.GONE);
        lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.topMargin = px(34);
        lp.leftMargin = px(70);
        root.addView(hint, lp);

        wantOptions = OPTIONS.equals(getIntent().getAction());
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(asleep);
        super.onDestroy();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MusicService.home(true);
    }

    @Override
    protected void onStop() {
        MusicService.home(false);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        showTiles();
        sky.onResume();
        if (wantOptions) showOptions();
        wantOptions = false;
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        drop(true);
        stopPlacing();
        sky.onPause(); // nothing is drawn while an app is open
    }

    /** Home pressed while already here: back to the start. Held: the options. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        drop(true);
        stopPlacing();
        closeOverlays();
        focus(0);
        if (!OPTIONS.equals(intent.getAction())) return;
        if (resumed) showOptions();
        else wantOptions = true;
    }

    @Override
    public void onBackPressed() {
        stopPlacing();
        closeOverlay(); // and never leave the home screen
    }

    static void open(Context c, Intent i) {
        HomeService.opening();
        ComponentName app = i.resolveActivity(c.getPackageManager());
        MusicService.opening(app == null ? "" : app.getPackageName());
        try {
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Toast.makeText(c, "Couldn't open that", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- Home ----

    private void showTiles() {
        List<String> apps = apps();
        // Only rebuild when the choice of apps changed, or one of them was updated
        String now = state(apps);
        if (now.equals(shown)) return;
        shown = now;

        tiles.removeAllViews();
        home.clear();
        plus = null;
        int n = Math.min(apps.size() + 1, MAX_TILES); // one extra for the plus, if there's room
        for (int i = 0; i < n; i++) {
            if (i % PER_ROW == 0) {
                LinearLayout row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) lp.topMargin = px(20);
                tiles.addView(row, lp);
            }
            Tile t;
            if (i < apps.size()) {
                t = tile(apps.get(i), name(apps.get(i)), 190, i % PER_ROW > 0, false);
                t.setOnClickListener(v -> {
                    if (placing != null) place(home.indexOf(t));
                    else t.launch();
                });
                t.setOnLongClickListener(v -> {
                    if (placing == null) showMenu(t);
                    return true;
                });
                home.add(t);
            } else {
                t = tile("", "Add an app", 190, i % PER_ROW > 0, false);
                t.setOnClickListener(v -> {
                    if (placing != null) place(home.size());
                    else pick("Add an app", home.size());
                });
                plus = t;
            }
            ((ViewGroup) tiles.getChildAt(i / PER_ROW)).addView(t);
        }
        if (overlays.isEmpty()) focus(0);
    }

    /** Packages to show: the ones chosen on the TV or, until then, those in apps.xml. */
    private List<String> apps() {
        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        List<String> want = new ArrayList<>();
        if (prefs.contains("order")) {
            want.addAll(Arrays.asList(prefs.getString("order", "").split(",")));
        } else {
            for (String app : getResources().getStringArray(R.array.apps)) want.add(app.split("\\|")[0]);
        }
        List<String> apps = new ArrayList<>();
        for (String pkg : want) {
            if (apps.size() < MAX_TILES && !pkg.isEmpty() && !apps.contains(pkg)
                    && getPackageManager().getLeanbackLaunchIntentForPackage(pkg) != null) apps.add(pkg);
        }
        return apps;
    }

    /** The short name from apps.xml if it has one, otherwise what the app calls itself. */
    private String name(String pkg) {
        for (String app : getResources().getStringArray(R.array.apps)) {
            String[] a = app.split("\\|");
            if (a[0].equals(pkg)) return a[1];
        }
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private String state(List<String> apps) {
        StringBuilder s = new StringBuilder("apps:");
        for (String pkg : apps) s.append(pkg).append(updated(pkg)).append(',');
        return s.toString();
    }

    private List<String> current() {
        List<String> apps = new ArrayList<>();
        for (Tile t : home) apps.add(t.pkg);
        return apps;
    }

    private void save(List<String> apps) {
        getPreferences(MODE_PRIVATE).edit().putString("order", String.join(",", apps)).apply();
    }

    private long updated(String pkg) {
        try {
            PackageInfo p = getPackageManager().getPackageInfo(pkg, 0);
            return p.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private void focus(int i) {
        if (i < home.size()) home.get(i).requestFocus();
        else if (plus != null) plus.requestFocus();
        else if (!home.isEmpty()) home.get(home.size() - 1).requestFocus();
    }

    // ---- Choosing apps ----

    private void showMenu(Tile t) {
        LinearLayout list = column();
        list.addView(line("Move", true, () -> {
            closeOverlay();
            lift(t);
        }));
        list.addView(line("Replace with another app", true, () -> {
            closeOverlay();
            pick("Replace " + t.name, home.indexOf(t));
        }));
        list.addView(line("Remove from home screen", true, () -> {
            closeOverlay();
            int at = home.indexOf(t);
            remove(t.pkg);
            focus(Math.min(at, Math.max(0, home.size() - 1)));
        }));
        showOverlay(t.name, null, list);
    }

    private void remove(String pkg) {
        List<String> apps = current();
        apps.remove(pkg);
        save(apps);
        showTiles();
    }

    /** Hold OK in the all apps list. */
    private void showAppMenu(Tile app) {
        LinearLayout list = column();
        if (current().contains(app.pkg)) {
            list.addView(line("Remove from home screen", true, () -> {
                remove(app.pkg);
                closeOverlay();
                Toast.makeText(this, app.name + " is off your home screen", Toast.LENGTH_SHORT).show();
            }));
        } else {
            list.addView(line("Add to home screen", true, () -> startPlacing(app)));
        }
        boolean builtIn = builtIn(app.pkg);
        if (!builtIn) list.addView(line("Uninstall", true, () -> {
            closeOverlay();
            // Android asks for confirmation
            startActivityForResult(new Intent(Intent.ACTION_UNINSTALL_PACKAGE,
                    Uri.parse("package:" + app.pkg)).putExtra(Intent.EXTRA_RETURN_RESULT, true), UNINSTALL);
        }));
        showOverlay(app.name, builtIn ? "Came with the TV, so it can't be uninstalled" : null, list);
    }

    private boolean builtIn(String pkg) {
        try {
            return (getPackageManager().getApplicationInfo(pkg, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return true;
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != UNINSTALL || result != RESULT_OK || overlays.isEmpty()) return;
        // Reopen the list without the app that's gone
        closeOverlays();
        showTiles();
        showApps();
    }

    /** Choose an app for a slot, from the ones that aren't on the home screen yet. */
    private void pick(String title, int slot) {
        LinearLayout grid = appGrid(new HashSet<>(current()), t -> t.setOnClickListener(v -> {
            closeOverlay();
            put(t.pkg, slot);
        }));
        if (grid.getChildCount() == 0) {
            Toast.makeText(this, "All your apps are already here", Toast.LENGTH_SHORT).show();
            return;
        }
        showOverlay(title, null, grid);
    }

    /** Back to the home screen to choose which tile this app goes on. */
    private void startPlacing(Tile app) {
        closeOverlays();
        placing = app.pkg;
        hint("Choose a tile for " + app.name + ". Back cancels");
        bar.setVisibility(View.INVISIBLE); // keeps focus on the tiles
        focus(0);
    }

    private void place(int slot) {
        String pkg = placing;
        stopPlacing();
        put(pkg, slot);
    }

    private void stopPlacing() {
        if (placing == null) return;
        placing = null;
        hint(null);
        bar.setVisibility(View.VISIBLE);
    }

    /** Instructions in place of the clock, or null to bring the clock back. */
    private void hint(String text) {
        hint.setText(text);
        hint.setVisibility(text == null ? View.GONE : View.VISIBLE);
        clock.setVisibility(text == null ? View.VISIBLE : View.INVISIBLE);
    }

    private void put(String pkg, int slot) {
        List<String> apps = current();
        if (slot < apps.size()) apps.set(slot, pkg);
        else apps.add(pkg);
        save(apps);
        showTiles();
        focus(slot);
    }

    // ---- Moving tiles ----

    private void lift(Tile t) {
        moving = t;
        before = new ArrayList<>(home);
        slotX = new int[home.size()];
        slotY = new int[home.size()];
        for (int i = 0; i < home.size(); i++) {
            slotX[i] = home.get(i).getLeft();
            slotY[i] = ((View) home.get(i).getParent()).getTop();
            if (home.get(i) != t) home.get(i).animate().alpha(0.4f).setDuration(150);
        }
        if (plus != null) plus.animate().alpha(0.4f).setDuration(150);
        bar.animate().alpha(0.4f).setDuration(150);
        hint("Arrows move, OK saves. Back cancels");
        t.setLifted(true);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (moving == null) return super.dispatchKeyEvent(e);
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        int at = home.indexOf(moving);
        int col = at % PER_ROW;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down && col > 0) swap(at, at - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down && col < PER_ROW - 1) swap(at, at + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) swap(at, at - PER_ROW);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) swap(at, at + PER_ROW);
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (down) drop(false);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                // The press that picked the tile up is still repeating. Only a new one drops it,
                // and the tile needs to see the first one let go.
                if (!down) return super.dispatchKeyEvent(e);
                if (e.getRepeatCount() == 0) drop(true);
                return true;
            default:
                return super.dispatchKeyEvent(e);
        }
    }

    private void swap(int a, int b) {
        if (b < 0 || b >= home.size()) return;
        List<Tile> next = new ArrayList<>(home);
        Collections.swap(next, a, b);
        arrange(next);
    }

    /** Put the tiles in a new order, sliding each one over from where it was. */
    private void arrange(List<Tile> next) {
        float[] x = new float[next.size()];
        float[] y = new float[next.size()];
        for (int i = 0; i < x.length; i++) {
            Tile t = next.get(i);
            int old = home.indexOf(t);
            x[i] = slotX[old] + t.getTranslationX() - slotX[i];
            y[i] = slotY[old] + t.getTranslationY() - slotY[i];
        }
        for (int r = 0; r < tiles.getChildCount(); r++) ((ViewGroup) tiles.getChildAt(r)).removeAllViews();
        for (int i = 0; i < x.length; i++) {
            Tile t = next.get(i);
            ViewGroup row = (ViewGroup) tiles.getChildAt(i / PER_ROW);
            ((LinearLayout.LayoutParams) t.getLayoutParams()).leftMargin = i % PER_ROW > 0 ? px(20) : 0;
            row.addView(t);
            // Keep the one being moved in front
            t.setTranslationZ(t == moving ? 1 : 0);
            if (t == moving) for (int r = 0; r < tiles.getChildCount(); r++) {
                tiles.getChildAt(r).setTranslationZ(r == i / PER_ROW ? 1 : 0);
            }
            t.setTranslationX(x[i]);
            t.setTranslationY(y[i]);
            t.animate().translationX(0).translationY(0).setDuration(220);
        }
        if (plus != null) ((ViewGroup) tiles.getChildAt(x.length / PER_ROW)).addView(plus);
        home.clear();
        home.addAll(next);
        moving.requestFocus();
    }

    /** Finish moving. Either save the new order or go back to the old one. */
    private void drop(boolean save) {
        if (moving == null) return;
        if (!save) arrange(before);
        for (Tile t : home) t.animate().alpha(1).setDuration(150);
        if (plus != null) plus.animate().alpha(1).setDuration(150);
        bar.animate().alpha(1).setDuration(150);
        moving.setLifted(false);
        moving = null;
        hint(null);
        if (!save) return;
        save(current());
        shown = state(current()); // already showing this order, so don't rebuild it next time
    }

    // ---- Options ----

    /** Hold Home, or hold OK on the settings button. */
    private void showOptions() {
        drop(true);
        stopPlacing();
        closeOverlays();
        LinearLayout list = column();
        int choice = Backdrop.choice(this);
        list.addView(line("Background: " + (choice == Backdrop.RANDOM ? "Random" : Backdrop.NAMES[choice]), true,
                this::showBackdrops));
        list.addView(line("TV settings", true, () -> open(this, new Intent(Settings.ACTION_SETTINGS))));
        showOverlay("Launcher options", null, list);
    }

    /** Each background shows behind the list as you move over it. */
    private void showBackdrops() {
        // Random shows one of the others, and starts with that one if it's picked
        int lucky = Backdrop.other(Backdrop.saved(this));
        LinearLayout list = column();
        for (int i = 0; i <= Backdrop.NAMES.length; i++) {
            boolean random = i == Backdrop.RANDOM;
            int style = random ? lucky : i;
            View v = line(random ? "Random" : Backdrop.NAMES[i], true, () -> {
                if (random) Backdrop.saveRandom(this, style);
                else Backdrop.save(this, style);
                closeOverlays();
            });
            View.OnFocusChangeListener colors = v.getOnFocusChangeListener();
            v.setOnFocusChangeListener((x, on) -> {
                colors.onFocusChange(x, on);
                if (on) sky.show(style);
            });
            list.addView(v);
        }
        // Back, or Home, puts the saved one on again
        showOverlay("Background", "OK keeps the one you're on. Back cancels. Random changes each time the TV wakes",
                list, SEE_THROUGH, () -> sky.show(Backdrop.saved(this)));
        list.getChildAt(Backdrop.choice(this)).requestFocus();
    }

    // ---- All apps and inputs ----

    private void showApps() {
        showOverlay("All apps", "Hold OK on an app for options",
                appGrid(new HashSet<>(), t -> t.setOnLongClickListener(v -> {
                    showAppMenu(t);
                    return true;
                })));
    }

    private LinearLayout appGrid(Set<String> skip, Consumer<Tile> setup) {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> found = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0);
        Collections.sort(found, new ResolveInfo.DisplayNameComparator(pm));
        LinearLayout list = column();
        LinearLayout row = null;
        Set<String> seen = new HashSet<>(skip);
        seen.add(getPackageName());
        int n = 0;
        for (ResolveInfo r : found) {
            String pkg = r.activityInfo.packageName;
            if (!seen.add(pkg)) continue;
            if (n % 5 == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                list.addView(row);
            }
            Tile t = tile(pkg, r.loadLabel(pm).toString(), 148, n++ % 5 > 0, true);
            setup.accept(t);
            row.addView(t);
        }
        return list;
    }

    private void showInputs() {
        TvInputManager tv = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        LinearLayout list = column();
        if (tv != null) {
            List<TvInputInfo> inputs = new ArrayList<>();
            Set<String> parents = new HashSet<>();
            for (TvInputInfo i : tv.getTvInputList()) {
                if (!i.isPassthroughInput() || i.isHidden(this)) continue;
                inputs.add(i);
                if (i.getParentId() != null) parents.add(i.getParentId());
            }
            Collections.sort(inputs, (a, b) -> name(a).compareToIgnoreCase(name(b)));
            for (TvInputInfo i : inputs) {
                // A named device (say, a console) replaces the port it's plugged into
                if (parents.contains(i.getId())) continue;
                boolean on = tv.getInputState(i.getId()) != TvInputManager.INPUT_STATE_DISCONNECTED;
                list.addView(line(name(i), on, () -> open(this, new Intent(Intent.ACTION_VIEW,
                        TvContract.buildChannelUriForPassthroughInput(i.getId())))));
            }
        }
        list.addView(line("Live TV", true, () -> open(this,
                new Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI))));
        showOverlay("Inputs", null, list);
    }

    private String name(TvInputInfo i) {
        CharSequence s = i.loadCustomLabel(this);
        if (s == null || s.length() == 0) s = i.loadLabel(this);
        return s == null ? i.getId() : s.toString();
    }

    private void showOverlay(String title, String note, LinearLayout content) {
        showOverlay(title, note, content, SOLID, null);
    }

    /** A page over the home screen. closed, if given, runs however the page goes away. */
    private void showOverlay(String title, String note, LinearLayout content, int shade, Runnable closed) {
        returnFocus.add(getCurrentFocus());
        onClose.add(closed);
        LinearLayout page = column();
        page.setPadding(px(70), px(40), px(70), px(30));
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(28);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setPadding(0, 0, 0, note == null ? px(20) : px(2));
        page.addView(heading);
        if (note != null) {
            TextView small = new TextView(this);
            small.setText(note);
            small.setTextColor(0xB3FFFFFF);
            small.setTextSize(14);
            small.setPadding(0, 0, 0, px(20));
            page.addView(small);
        }
        page.addView(content);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(shade);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setFocusable(false);
        scroll.addView(page);
        // Hide what's underneath, which keeps focus inside this page
        setUnderneath(View.INVISIBLE);
        overlays.add(scroll);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        scroll.setAlpha(0);
        scroll.animate().alpha(1).setDuration(160);
        content.requestFocus();
    }

    /** Close the top page and go back to whatever opened it. */
    private void closeOverlay() {
        if (overlays.isEmpty()) return;
        View top = overlays.remove(overlays.size() - 1);
        View focus = returnFocus.remove(returnFocus.size() - 1);
        Runnable closed = onClose.remove(onClose.size() - 1);
        if (closed != null) closed.run();
        setUnderneath(View.VISIBLE);
        if (focus != null && focus.isAttachedToWindow()) focus.requestFocus();
        else if (overlays.isEmpty()) focus(0);
        root.removeView(top);
    }

    private void closeOverlays() {
        while (!overlays.isEmpty()) closeOverlay();
    }

    private void setUnderneath(int visibility) {
        if (!overlays.isEmpty()) {
            overlays.get(overlays.size() - 1).setVisibility(visibility);
            return;
        }
        tiles.setVisibility(visibility);
        bar.setVisibility(visibility);
        clock.setVisibility(visibility);
    }

    // ---- Small views ----

    private Tile tile(String pkg, String name, int width, boolean gap, boolean labeled) {
        Tile t = new Tile(this, pkg, name, px(width), px(width * 9 / 16), dp, labeled);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        if (gap) lp.leftMargin = px(20);
        if (labeled) lp.bottomMargin = px(6);
        t.setLayoutParams(lp);
        return t;
    }

    private View button(int icon, String name, Runnable action) {
        ImageView v = new ImageView(this);
        v.setImageResource(icon);
        v.setContentDescription(name);
        v.setPadding(px(9), px(9), px(9), px(9));
        v.setBackground(highlight(20));
        v.setFocusable(true);
        v.setAlpha(0.75f);
        v.setOnFocusChangeListener((x, on) -> {
            v.setAlpha(on ? 1 : 0.75f);
            v.setColorFilter(on ? 0xFF10131F : Color.WHITE);
        });
        v.setOnClickListener(x -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(38), px(38));
        lp.leftMargin = px(8);
        v.setLayoutParams(lp);
        return v;
    }

    private View line(String text, boolean on, Runnable action) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(18);
        v.setTextColor(on ? Color.WHITE : 0x80FFFFFF);
        v.setPadding(px(18), px(11), px(18), px(11));
        v.setBackground(highlight(12));
        v.setFocusable(true);
        v.setOnFocusChangeListener((x, f) ->
                v.setTextColor(f ? 0xFF10131F : on ? Color.WHITE : 0x80FFFFFF));
        v.setOnClickListener(x -> action.run());
        v.setLayoutParams(new LinearLayout.LayoutParams(px(360), -2));
        return v;
    }

    private StateListDrawable highlight(int radius) {
        GradientDrawable white = new GradientDrawable();
        white.setColor(0xF2FFFFFF);
        white.setCornerRadius(px(radius));
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, white);
        return s;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setClipChildren(false);
        l.setClipToPadding(false);
        return l;
    }

    private int px(float v) {
        return Math.round(v * dp);
    }
}
