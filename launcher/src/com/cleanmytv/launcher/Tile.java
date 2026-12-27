package com.cleanmytv.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One app: its banner art, with its name underneath while focused. */
final class Tile extends LinearLayout {
    final String pkg;
    private final String name;
    private final float dp;
    private final FrameLayout card;
    private final TextView label;
    private boolean lifted;

    Tile(Context c, String pkg, String name, int w, int h, float dp) {
        super(c);
        this.pkg = pkg;
        this.name = name;
        this.dp = dp;
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
        setFocusable(true);
        setContentDescription(name);

        card = new FrameLayout(c);
        final float radius = 13 * dp;
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        card.setClipToOutline(true);
        card.setElevation(3 * dp);
        card.setBackgroundColor(0xFF2A2D3A);
        addView(card, new LayoutParams(w, h));
        fill(c, pkg, name, h);

        label = new TextView(c);
        label.setText(name);
        label.setTextColor(Color.WHITE);
        label.setTextSize(13);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setGravity(Gravity.CENTER);
        label.setSingleLine();
        label.setAlpha(0);
        LayoutParams lp = new LayoutParams(w, LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (11 * dp);
        addView(label, lp);

        final Intent launch = c.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        setOnClickListener(v -> HomeActivity.open(c, launch != null ? launch
                : new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("market://details?id=" + pkg))));

        setOnFocusChangeListener((v, on) -> highlight(on));
    }

    /** Picked up, so the arrows move it. */
    void setLifted(boolean on) {
        lifted = on;
        label.setText(on ? "Arrows move, OK saves" : name);
        highlight(isFocused());
    }

    private void highlight(boolean on) {
        float scale = !on ? 1 : lifted ? 1.2f : 1.11f;
        card.animate().scaleX(scale).scaleY(scale)
                .translationZ(on ? 16 * dp : 0)
                .setDuration(on ? 190 : 150)
                .setInterpolator(new DecelerateInterpolator(1.6f));
        label.animate().alpha(on ? 1 : 0).translationY(on && lifted ? 6 * dp : 0).setDuration(150);
    }

    private void fill(Context c, String pkg, String name, int h) {
        Drawable banner = banner(c.getPackageManager(), pkg);
        if (banner != null) {
            ImageView art = new ImageView(c);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setImageDrawable(banner);
            card.addView(art, new FrameLayout.LayoutParams(-1, -1));
            return;
        }
        // Not installed, or no banner: show the name instead
        TextView text = new TextView(c);
        text.setText(name);
        text.setTextColor(Color.WHITE);
        text.setTextSize(18);
        text.setGravity(Gravity.CENTER);
        card.addView(text, new FrameLayout.LayoutParams(-1, -1));
    }

    private static Drawable banner(PackageManager pm, String pkg) {
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) return null;
        try {
            ComponentName name = i.getComponent();
            ActivityInfo info = pm.getActivityInfo(name, 0);
            int id = info.banner != 0 ? info.banner : info.applicationInfo.banner;
            if (id == 0) return null;
            Resources r = pm.getResourcesForApplication(pkg);
            // Ask for the sharpest version the app ships
            return r.getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null);
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException e) {
            return null;
        }
    }
}
