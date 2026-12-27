package com.cleanmytv.launcher;

import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.dreams.DreamService;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;

import java.util.Calendar;

/** Screensaver: a dim version of the home screen's ribbons with a drifting clock. */
public final class ClockDream extends DreamService {
    private static final float LIGHT = 0.38f;
    private static final float ZOOM = 1.3f;
    private static final long STEP_MS = 50;
    private static final long REPAINT_MS = 10 * 60 * 1000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable step = this::drift;
    private final Runnable repaint = this::paint;
    private FrameLayout root;
    private ImageView sky;
    private View clock;
    private long started;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        sky = new ImageView(this);
        sky.setScaleType(ImageView.ScaleType.FIT_XY);
        sky.setScaleX(ZOOM);
        sky.setScaleY(ZOOM);
        root.addView(sky, new FrameLayout.LayoutParams(-1, -1));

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
        paint();
        drift();
    }

    @Override
    public void onDreamingStopped() {
        handler.removeCallbacksAndMessages(null);
        super.onDreamingStopped();
    }

    /** Different periods across and down, so the path takes hours to repeat. */
    private void drift() {
        double min = (SystemClock.uptimeMillis() - started) / 60000.0;
        float margin = 0.05f * root.getWidth();
        clock.setTranslationX(margin + (root.getWidth() - clock.getWidth() - 2 * margin)
                * wave(min / 14.6 + 0.12));
        clock.setTranslationY(margin + (root.getHeight() - clock.getHeight() - 2 * margin)
                * wave(min / 9.8 + 0.2));
        // The ribbons slide too, within the part that's zoomed off screen
        sky.setTranslationX((wave(min / 11.4) - 0.5f) * (ZOOM - 1) * root.getWidth());
        sky.setTranslationY((wave(min / 6.2) - 0.5f) * (ZOOM - 1) * root.getHeight());
        handler.postDelayed(step, STEP_MS);
    }

    /** 0 to 1 and back, once per turn. */
    private static float wave(double turns) {
        return (float) (0.5 - 0.5 * Math.cos(turns * 2 * Math.PI));
    }

    private void paint() {
        handler.postDelayed(repaint, REPAINT_MS);
        Calendar c = Calendar.getInstance();
        float hour = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f;
        new Thread(() -> {
            Bitmap b = Bitmap.createBitmap(Sky.pixels(960, 540, hour, LIGHT), 960, 540,
                    Bitmap.Config.ARGB_8888);
            handler.post(() -> sky.setImageBitmap(b));
        }).start();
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
