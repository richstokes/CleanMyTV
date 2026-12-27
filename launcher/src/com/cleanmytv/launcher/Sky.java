package com.cleanmytv.launcher;

import java.util.Random;

/** Paints the backdrop: ribbons of light on near-black, in colors that follow the time of day. */
final class Sky {
    // hour, base, main ribbon, second ribbon, bright edge
    private static final int[][] KEYS = {
            {0, 0x020309, 0x1B1FB8, 0x5A0FA8, 0x2FA8FF},
            {5, 0x04030C, 0x4A12B0, 0xB0126E, 0xFF5A7A},
            {8, 0x05040A, 0xC21E4E, 0xE0561A, 0xFFB040},
            {10, 0x03040E, 0x5A1CD0, 0xB01890, 0xB070FF},
            {12, 0x01060E, 0x0048D8, 0x00899C, 0x38E0FF},
            {16, 0x02050E, 0x1238D0, 0x6A1CC8, 0x4CB4FF},
            {18, 0x07030B, 0xB0105A, 0xE0401A, 0xFF9A3C},
            {21, 0x04030C, 0x6A10B8, 0xC01458, 0xFF4F8A},
            {24, 0x020309, 0x1B1FB8, 0x5A0FA8, 0x2FA8FF},
    };

    /** ARGB pixels for the given time, with light from 0 to 1. No Android classes, so it can be previewed off the TV. */
    static int[] pixels(int w, int h, float hour, float light) {
        int i = 0;
        while (i < KEYS.length - 2 && hour >= KEYS[i + 1][0]) i++;
        float t = (hour - KEYS[i][0]) / (KEYS[i + 1][0] - KEYS[i][0]);
        float[] base = mix(KEYS[i][1], KEYS[i + 1][1], t);
        float[] one = mix(KEYS[i][2], KEYS[i + 1][2], t);
        float[] two = mix(KEYS[i][3], KEYS[i + 1][3], t);
        float[] edge = mix(KEYS[i][4], KEYS[i + 1][4], t);

        Random noise = new Random(1);
        int[] px = new int[w * h];
        for (int x = 0; x < w; x++) {
            float u = x / (float) w;
            // Where each ribbon's bright edge runs, and how bright it is along the way
            float a = 0.21f + 0.17f * sin(u * 3.4f + 0.5f) + 0.05f * sin(u * 8.3f + 1);
            float b = 0.70f + 0.17f * sin(u * 2.9f + 3.3f) + 0.05f * sin(u * 7.1f);
            float glowA = 0.35f + 0.65f * sq(sin(u * 2.3f + 0.35f));
            float glowB = 0.30f + 0.70f * sq(sin(u * 2.6f + 1.9f));
            for (int y = 0; y < h; y++) {
                float v = y / (float) h;
                float r1 = ribbon(v - a, 0.30f) * glowA;
                float r2 = ribbon(v - b, 0.34f) * glowB;
                float e = (line(v - a) * glowA + 0.8f * line(v - b) * glowB) * 0.55f;
                // Keep the top right dark, behind the clock and buttons
                float shade = 1 - 0.55f * smooth((u - 0.45f) / 0.4f) * smooth((0.32f - v) / 0.25f);
                // One value of noise per pixel hides banding in the dark areas
                float n = noise.nextFloat();
                int c = 0xFF;
                for (int k = 0; k < 3; k++) {
                    float s = base[k] + (one[k] * r1 + two[k] * r2 + edge[k] * e) * shade;
                    // Roll off highlights instead of clipping them
                    s = light * 255 * (1 - (float) Math.exp(-s / 210));
                    c = c << 8 | Math.max(0, Math.min(255, (int) (s + n)));
                }
                px[y * w + x] = c;
            }
        }
        return px;
    }

    /** Sharp above, long soft falloff below, like a fold of silk. */
    private static float ribbon(float d, float length) {
        return d < 0 ? (float) Math.exp(d / 0.035f) : (float) Math.exp(-d / length * 2.2f);
    }

    private static float line(float d) {
        return (float) Math.exp(-sq(d / 0.022f));
    }

    private static float smooth(float x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    private static float sin(float x) {
        return (float) Math.sin(x);
    }

    private static float sq(float x) {
        return x * x;
    }

    private static float[] mix(int a, int b, float t) {
        float[] out = new float[3];
        for (int k = 0; k < 3; k++) {
            int s = 16 - 8 * k;
            out[k] = (a >> s & 255) * (1 - t) + (b >> s & 255) * t;
        }
        return out;
    }

    private Sky() {
    }
}
