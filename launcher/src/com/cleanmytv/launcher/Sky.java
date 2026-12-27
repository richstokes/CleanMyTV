package com.cleanmytv.launcher;

import android.graphics.Bitmap;

import java.util.Random;

/** Paints the backdrop: a soft sky that follows the time of day. */
final class Sky {
    // hour, top, middle, horizon. Kept dark enough for white text to read.
    private static final int[][] KEYS = {
            {0, 0x05070F, 0x0B1024, 0x182046},
            {5, 0x080B1C, 0x1A1D42, 0x4A3560},
            {7, 0x1B2A4E, 0x4F4A74, 0xB0776F},
            {10, 0x12395E, 0x2A6088, 0x6C9DB2},
            {15, 0x123558, 0x2C5B83, 0x7F9FAC},
            {18, 0x1C1C44, 0x553A68, 0xB56A5C},
            {20, 0x0B0E24, 0x20204A, 0x543A66},
            {24, 0x05070F, 0x0B1024, 0x182046},
    };

    static Bitmap paint(int w, int h, float hour) {
        int i = 0;
        while (i < KEYS.length - 2 && hour >= KEYS[i + 1][0]) i++;
        float t = (hour - KEYS[i][0]) / (KEYS[i + 1][0] - KEYS[i][0]);
        float[] top = mix(rgb(KEYS[i][1]), rgb(KEYS[i + 1][1]), t);
        float[] mid = mix(rgb(KEYS[i][2]), rgb(KEYS[i + 1][2]), t);
        float[] low = mix(rgb(KEYS[i][3]), rgb(KEYS[i + 1][3]), t);

        Random noise = new Random(1);
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float u = x / (float) w;
                // Tilt and bend the horizon so it doesn't look like a flat ramp
                float v = y / (float) h + 0.16f * (u - 0.5f) - 0.22f * (u - 0.3f) * (u - 0.3f);
                v = Math.max(0, Math.min(1, v));
                float a = smooth(Math.min(1, v / 0.55f));
                float b = smooth(Math.max(0, (v - 0.4f) / 0.6f));
                // One value of noise per pixel hides banding in the dark areas
                float n = noise.nextFloat();
                int c = 0xFF;
                for (int k = 0; k < 3; k++) {
                    float s = top[k] + (mid[k] - top[k]) * a;
                    s += (low[k] - s) * b;
                    c = c << 8 | Math.max(0, Math.min(255, (int) (s + n)));
                }
                px[y * w + x] = c;
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private static float smooth(float x) {
        return x * x * (3 - 2 * x);
    }

    private static float[] rgb(int c) {
        return new float[]{c >> 16 & 255, c >> 8 & 255, c & 255};
    }

    private static float[] mix(float[] a, float[] b, float t) {
        return new float[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t,
                a[2] + (b[2] - a[2]) * t};
    }

    private Sky() {
    }
}
