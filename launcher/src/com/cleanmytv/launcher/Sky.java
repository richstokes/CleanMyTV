package com.cleanmytv.launcher;

/** The backdrop's colors, which follow the time of day. {@link Backdrop} does the drawing. */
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

    /** Base, main ribbon, second ribbon and bright edge for the given hour: four RGB colors, each part 0 to 1. */
    static float[] colors(float hour) {
        int i = 0;
        while (i < KEYS.length - 2 && hour >= KEYS[i + 1][0]) i++;
        float t = (hour - KEYS[i][0]) / (KEYS[i + 1][0] - KEYS[i][0]);
        float[] out = new float[12];
        for (int c = 0; c < 4; c++) {
            int a = KEYS[i][c + 1], b = KEYS[i + 1][c + 1];
            for (int k = 0; k < 3; k++) {
                int s = 16 - 8 * k;
                out[c * 3 + k] = ((a >> s & 255) * (1 - t) + (b >> s & 255) * t) / 255f;
            }
        }
        return out;
    }

    private Sky() {
    }
}
