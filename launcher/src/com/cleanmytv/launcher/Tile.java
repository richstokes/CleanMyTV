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
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One app: its banner art, ringed while focused. In lists its name shows underneath too. */
final class Tile extends LinearLayout {
    final String pkg;
    final String name;
    private final float dp;
    private final FrameLayout frame;
    private final FrameLayout card;
    private final View shade;
    private final View ring;
    private final TextView label; // null on the home screen
    private boolean lifted;

    Tile(Context c, String pkg, String name, int w, int h, float dp, boolean labeled) {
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
        fill(c, pkg, name, h);
        // Dims every tile except the focused one
        shade = new View(c);
        shade.setBackgroundColor(0x38000000);
        card.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        // A faint edge, so dark banners don't melt into the backdrop
        GradientDrawable edge = new GradientDrawable();
        edge.setCornerRadius(radius);
        edge.setStroke(Math.round(dp), 0x2BFFFFFF);
        card.setForeground(edge);

        ring = new View(c);
        GradientDrawable line = new GradientDrawable();
        line.setCornerRadius(radius + 5 * dp);
        line.setStroke(Math.round(2 * dp), Color.WHITE);
        ring.setBackground(line);
        ring.setOutlineProvider(null); // no shadow of its own
        ring.setTranslationZ(20 * dp); // above the card's shadow
        ring.setAlpha(0);
        int out = Math.round(5 * dp);
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(w + 2 * out, h + 2 * out);
        rp.leftMargin = -out;
        rp.topMargin = -out;

        // The card and its ring grow together
        frame = new FrameLayout(c);
        frame.setClipChildren(false);
        frame.setClipToPadding(false);
        frame.addView(card, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(ring, rp);
        addView(frame, new LayoutParams(w, h));

        if (labeled) {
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
        } else {
            label = null;
        }

        setOnClickListener(v -> launch());

        setOnFocusChangeListener((v, on) -> highlight(on));
    }

    void launch() {
        HomeActivity.open(getContext(),
                getContext().getPackageManager().getLeanbackLaunchIntentForPackage(pkg));
    }

    /** Picked up, so the arrows move it. */
    void setLifted(boolean on) {
        lifted = on;
        highlight(isFocused());
    }

    private void highlight(boolean on) {
        float scale = !on ? 1 : lifted ? 1.2f : 1.07f;
        frame.animate().scaleX(scale).scaleY(scale)
                .setDuration(on ? 190 : 150)
                .setInterpolator(new DecelerateInterpolator(1.6f));
        card.animate().translationZ(on ? 16 * dp : 0).setDuration(on ? 190 : 150);
        ring.animate().alpha(on ? 1 : 0).setDuration(150);
        shade.animate().alpha(on ? 0 : 1).setDuration(150);
        if (label != null) label.animate().alpha(on ? 1 : 0).setDuration(150);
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
        // No banner: show the name instead, or a plus on the tile for adding apps
        TextView text = new TextView(c);
        text.setText(pkg.isEmpty() ? "+" : name);
        text.setTextColor(Color.WHITE);
        text.setTextSize(pkg.isEmpty() ? 36 : 18);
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
