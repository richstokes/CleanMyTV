package com.cleanmytv.launcher;

import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.dreams.DreamService;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextClock;

/** Screensaver: a dim version of the home screen's background with a drifting clock. */
public final class ClockDream extends DreamService {
    private static final float LIGHT = 0.38f;
    private static final long STEP_MS = 50;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable step = this::drift;
    private FrameLayout root;
    private Backdrop sky;
    private View clock;
    private long started;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        MusicService.dreaming(true);
        setInteractive(false);
        setFullscreen(true);

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        sky = new Backdrop(this, LIGHT);
        root.addView(sky, new FrameLayout.LayoutParams(-1, -1));
        // The backdrop is on a surface behind this window. Android only keeps the parts of the
        // window that hold a view, worked out before the clock moves, so the clock got cut off.
        // A view over everything keeps the whole window.
        root.addView(new View(this), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(text("h:mm", "H:mm", 92, "sans-serif-thin", 0xC8FFFFFF));
        box.addView(text("EEEE, MMMM d", "EEEE, d MMMM", 17, "sans-serif", 0x90FFFFFF));
        // Drawn once a minute, then only moved
        box.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        box.setAlpha(0);
        clock = box;
        root.addView(box, new FrameLayout.LayoutParams(-2, -2));
        setContentView(root);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        started = SystemClock.uptimeMillis();
        clock.animate().alpha(1).setDuration(1500);
        sky.onResume();
        drift();
    }

    @Override
    public void onDetachedFromWindow() {
        MusicService.dreaming(false);
        super.onDetachedFromWindow();
    }

    @Override
    public void onDreamingStopped() {
        handler.removeCallbacksAndMessages(null);
        sky.onPause();
        super.onDreamingStopped();
    }

    /** The clock wanders so it can't burn in. Different periods across and down, so the path takes hours to repeat. */
    private void drift() {
        double min = (SystemClock.uptimeMillis() - started) / 60000.0;
        float margin = 0.05f * root.getWidth();
        clock.setTranslationX(margin + (root.getWidth() - clock.getWidth() - 2 * margin)
                * wave(min / 14.6 + 0.12));
        clock.setTranslationY(margin + (root.getHeight() - clock.getHeight() - 2 * margin)
                * wave(min / 9.8 + 0.2));
        handler.postDelayed(step, STEP_MS);
    }

    /** 0 to 1 and back, once per turn. */
    private static float wave(double turns) {
        return (float) (0.5 - 0.5 * Math.cos(turns * 2 * Math.PI));
    }

    private TextClock text(String h12, String h24, int size, String font, int color) {
        TextClock t = new TextClock(this);
        t.setFormat12Hour(h12);
        t.setFormat24Hour(h24);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(font, Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }
}
