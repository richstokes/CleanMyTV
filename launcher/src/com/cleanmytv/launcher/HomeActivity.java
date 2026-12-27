package com.cleanmytv.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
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
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class HomeActivity extends Activity {
    private static final int PER_ROW = 4;
    private static final float SKY_ZOOM = 1.25f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable skyTick = this::paintSky;
    private final Runnable driftTick = this::drift;
    private float dp;
    private FrameLayout root;
    private ImageView sky;
    private LinearLayout tiles;
    private LinearLayout bar;
    private View overlay;
    private View returnFocus;
    private String shown = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        dp = getResources().getDisplayMetrics().density;

        root = new FrameLayout(this);
        root.setClipChildren(false);
        setContentView(root);

        sky = new ImageView(this);
        sky.setScaleType(ImageView.ScaleType.FIT_XY);
        root.addView(sky, new FrameLayout.LayoutParams(-1, -1));

        tiles = column();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = px(34);
        root.addView(tiles, lp);

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout buttons = new LinearLayout(this);
        buttons.addView(button(R.drawable.ic_inputs, "Inputs", this::showInputs));
        buttons.addView(button(R.drawable.ic_apps, "All apps", this::showApps));
        buttons.addView(button(R.drawable.ic_settings, "Settings",
                () -> open(this, new Intent(Settings.ACTION_SETTINGS))));
        bar.addView(buttons);
        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("H:mm");
        clock.setTextColor(Color.WHITE);
        clock.setTextSize(21);
        clock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.leftMargin = px(14);
        bar.addView(clock, cp);
        lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        lp.topMargin = px(30);
        lp.rightMargin = px(70);
        root.addView(bar, lp);
    }

    @Override
    protected void onResume() {
        super.onResume();
        showTiles();
        paintSky();
        drift();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(skyTick);
        handler.removeCallbacks(driftTick);
    }

    /** Home pressed while already here: back to the start. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        closeOverlay();
        focusFirst();
    }

    @Override
    public void onBackPressed() {
        closeOverlay(); // and never leave the home screen
    }

    static void open(Context c, Intent i) {
        HomeService.opening();
        try {
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Toast.makeText(c, "Couldn't open that", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- Home ----

    private void showTiles() {
        String[] apps = getResources().getStringArray(R.array.apps);
        // Only rebuild when one of the apps was installed, updated or removed
        StringBuilder now = new StringBuilder();
        for (String app : apps) now.append(app).append(updated(app.split("\\|")[0]));
        if (now.toString().equals(shown)) return;
        shown = now.toString();

        tiles.removeAllViews();
        LinearLayout row = null;
        for (int i = 0; i < apps.length; i++) {
            if (i % PER_ROW == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) lp.topMargin = px(12);
                tiles.addView(row, lp);
            }
            String[] app = apps[i].split("\\|");
            row.addView(tile(app[0], app[1], 190, i % PER_ROW > 0));
        }
        focusFirst();
    }

    private long updated(String pkg) {
        try {
            PackageInfo p = getPackageManager().getPackageInfo(pkg, 0);
            return p.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private void focusFirst() {
        if (tiles.getChildCount() > 0) ((ViewGroup) tiles.getChildAt(0)).getChildAt(0).requestFocus();
    }

    /** Follows the TV's uptime, so the background doesn't jump when you come back to it. */
    private void drift() {
        handler.removeCallbacks(driftTick);
        Drift.slide(sky, SKY_ZOOM, SystemClock.elapsedRealtime() / 60000.0);
        handler.postDelayed(driftTick, Drift.STEP_MS);
    }

    private void paintSky() {
        handler.removeCallbacks(skyTick);
        handler.postDelayed(skyTick, 10 * 60 * 1000);
        Calendar c = Calendar.getInstance();
        float hour = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f;
        new Thread(() -> {
            Bitmap b = Bitmap.createBitmap(Sky.pixels(960, 540, hour, 1), 960, 540,
                    Bitmap.Config.ARGB_8888);
            handler.post(() -> sky.setImageBitmap(b));
        }).start();
    }

    // ---- All apps and inputs ----

    private void showApps() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> found = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0);
        Collections.sort(found, new ResolveInfo.DisplayNameComparator(pm));
        LinearLayout list = column();
        LinearLayout row = null;
        Set<String> seen = new HashSet<>();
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
            row.addView(tile(pkg, r.loadLabel(pm).toString(), 148, n++ % 5 > 0));
        }
        showOverlay("All apps", list);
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
        showOverlay("Inputs", list);
    }

    private String name(TvInputInfo i) {
        CharSequence s = i.loadCustomLabel(this);
        if (s == null || s.length() == 0) s = i.loadLabel(this);
        return s == null ? i.getId() : s.toString();
    }

    private void showOverlay(String title, LinearLayout content) {
        returnFocus = getCurrentFocus();
        LinearLayout page = column();
        page.setPadding(px(70), px(40), px(70), px(30));
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(28);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setPadding(0, 0, 0, px(20));
        page.addView(heading);
        page.addView(content);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xE60A0C16);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setFocusable(false);
        scroll.addView(page);
        overlay = scroll;
        // Keep focus inside the overlay
        tiles.setVisibility(View.INVISIBLE);
        bar.setVisibility(View.INVISIBLE);
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        overlay.setAlpha(0);
        overlay.animate().alpha(1).setDuration(160);
        content.requestFocus();
    }

    private void closeOverlay() {
        if (overlay == null) return;
        tiles.setVisibility(View.VISIBLE);
        bar.setVisibility(View.VISIBLE);
        if (returnFocus != null) returnFocus.requestFocus();
        root.removeView(overlay);
        overlay = null;
    }

    // ---- Small views ----

    private Tile tile(String pkg, String name, int width, boolean gap) {
        Tile t = new Tile(this, pkg, name, px(width), px(width * 9 / 16), dp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        if (gap) lp.leftMargin = px(20);
        lp.bottomMargin = px(6);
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
