package com.cleanmytv.launcher;

import android.view.View;

/** Slow movement shared by the home screen and the screensaver. */
final class Drift {
    static final long STEP_MS = 50;

    /** Slide a full-screen view around within the part that zooming pushes off screen. */
    static void slide(View v, float zoom, double minutes) {
        v.setScaleX(zoom);
        v.setScaleY(zoom);
        // Across and back in about two minutes, up and down in about one: slow, but you can see it
        v.setTranslationX((wave(minutes / 1.9) - 0.5f) * (zoom - 1) * v.getWidth());
        v.setTranslationY((wave(minutes / 1.1) - 0.5f) * (zoom - 1) * v.getHeight());
    }

    /** 0 to 1 and back, once per turn. */
    static float wave(double turns) {
        return (float) (0.5 - 0.5 * Math.cos(turns * 2 * Math.PI));
    }

    private Drift() {
    }
}
