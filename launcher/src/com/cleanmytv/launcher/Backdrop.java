package com.cleanmytv.launcher;

import android.content.Context;
import android.graphics.PixelFormat;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Random;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * The moving background, drawn by the GPU every frame. There are a few to choose from, and the
 * choice is shared by the home screen and the screensaver. Ribbons, Glow and Contours take their
 * colors from {@link Sky}. The rest keep their own, since water is blue and fire isn't.
 *
 * The first four are one fragment shader each, and Life's is shown a game that's played here.
 * Caustics, Fireplace and Galaxy are scenes with depth to them, built from a few pictures drawn
 * each frame and thousands of small squares.
 * Anything that depends on the time is worked out here and handed over in p[], already wrapped
 * to a small range: the TV's uptime is too big a number for the GPU to do smooth arithmetic on.
 */
final class Backdrop extends GLSurfaceView implements GLSurfaceView.Renderer {
    static final String[] NAMES = {"Ribbons", "Glow", "Contours", "Life", "Caustics", "Fireplace", "Galaxy"};
    // Not a background: the choice that means a different one each time the launcher starts or the TV wakes
    static final int RANDOM = NAMES.length;
    private static final int RIBBONS = 0, GLOW = 1, CONTOURS = 2, LIFE = 3, CAUSTICS = 4, FIREPLACE = 5, GALAXY = 6;
    // Soft ones are drawn at half the UI's size and scaled up. Thin lines need every pixel.
    private static final boolean[] FULL_SIZE = {false, false, true, true, true, false, true};
    private static final int W = 960, H = 540;
    // The sheet of light in Caustics: this many squares, reaching a little past the picture's edges
    private static final int SHEET_W = 300, SHEET_H = 170;
    private static final float SHEET_OVER = 0.12f;
    // How far the water bends the light. Red bends a little less than green, and blue a little more.
    private static final float BEND = 0.62f, SPREAD = 0.015f;
    // The waves in Caustics, as in its vertex shader: how many fit across the picture each way
    private static final int[][] WAVES = {{1, 1}, {-1, 2}, {2, -1}, {-2, -2}, {1, 3}, {3, 1}, {-2, 3}, {3, -2},
            {-4, -1}, {1, -4}};
    // The pictures that Caustics and Fireplace draw into each frame are this big, square
    private static final int DRAWN = 512;
    private static final int MOTES = 700, SPARKS = 240;
    // How fast the swimmer in Caustics goes
    private static final double SWIM = 0.07;
    private static final int GRAIN = 64;
    // Everything in the fire runs at this fraction of the speed it was first tuned at, which was too lively
    private static final double FIRE_PACE = 0.72;
    private static final float ASPECT = 16 / 9f;
    // The board in Life is this many cells each way, and joins up with itself at the edges. A power
    // of two, so its textures can repeat.
    private static final int BOARD = 64;
    // Generations a second
    private static final double LIFE_PACE = 4;
    // Things to drop onto the board when it goes quiet: a glider, the R-pentomino, an acorn, a
    // spaceship, diehard and a ring
    private static final int[][][] SHAPES = {
            {{1, 0}, {2, 1}, {0, 2}, {1, 2}, {2, 2}},
            {{1, 0}, {2, 0}, {0, 1}, {1, 1}, {1, 2}},
            {{1, 0}, {3, 1}, {0, 2}, {1, 2}, {4, 2}, {5, 2}, {6, 2}},
            {{1, 0}, {4, 0}, {0, 1}, {0, 2}, {4, 2}, {0, 3}, {1, 3}, {2, 3}, {3, 3}},
            {{6, 0}, {0, 1}, {1, 1}, {1, 2}, {5, 2}, {6, 2}, {7, 2}},
            {{2, 0}, {3, 0}, {4, 0}, {0, 2}, {5, 2}, {0, 3}, {5, 3}, {0, 4}, {5, 4}, {2, 5}, {3, 5}, {4, 5}}};
    // A cell's color as it ages: how old it is by the time it has fully turned each one
    private static final float[][] NEON = {{0.30f, 0.95f, 1.00f}, {0.00f, 0.78f, 1.00f}, {0.32f, 0.24f, 1.00f},
            {1.00f, 0.08f, 0.72f}, {1.00f, 0.50f, 0.10f}};
    private static final float[][] NEON_AT = {{0, 2}, {3, 12}, {12, 34}, {60, 130}};

    /** What was picked in the options: one of the backgrounds, or RANDOM. */
    static int choice(Context c) {
        int style = c.getSharedPreferences("backdrop", Context.MODE_PRIVATE).getInt("style", RIBBONS);
        return style >= 0 && style <= RANDOM ? style : RIBBONS;
    }

    /** The background to draw. With RANDOM picked, that's whichever one it's on for now. */
    static int saved(Context c) {
        int style = choice(c);
        if (style == RANDOM) style = c.getSharedPreferences("backdrop", Context.MODE_PRIVATE).getInt("now", RIBBONS);
        return style >= 0 && style < NAMES.length ? style : RIBBONS;
    }

    static void save(Context c, int style) {
        c.getSharedPreferences("backdrop", Context.MODE_PRIVATE).edit().putInt("style", style).apply();
    }

    /** Picks RANDOM, starting with this background. */
    static void saveRandom(Context c, int first) {
        c.getSharedPreferences("backdrop", Context.MODE_PRIVATE).edit().putInt("style", RANDOM)
                .putInt("now", first).apply();
    }

    /** With RANDOM picked, moves on to another background. Otherwise does nothing. */
    static void roll(Context c) {
        if (choice(c) == RANDOM) saveRandom(c, other(saved(c)));
    }

    /** Any background but this one. */
    static int other(int style) {
        int next = new Random().nextInt(NAMES.length - 1);
        return next < style ? next : next + 1;
    }

    private static final String VERTEX = ""
            + "attribute vec2 pos;\n"
            + "uniform vec2 grainScale;\n"
            + "varying vec2 uv;\n"
            + "varying vec2 grainAt;\n"
            + "void main() {\n"
            + "  uv = vec2(pos.x * 0.5 + 0.5, 0.5 - pos.y * 0.5);\n"
            + "  grainAt = uv * grainScale;\n"
            + "  gl_Position = vec4(pos, 0.0, 1.0);\n"
            + "}\n";

    private static final String SHARED = ""
            + "#ifdef GL_FRAGMENT_PRECISION_HIGH\n"
            + "precision highp float;\n"
            + "#else\n"
            + "precision mediump float;\n"
            + "#endif\n"
            + "uniform vec3 base, one, two, edge;\n"
            + "uniform float light;\n"
            + "uniform float p[16];\n"
            + "uniform sampler2D grain;\n" // random values, one per pixel
            + "uniform sampler2D noise;\n" // random values that blend into each other
            + "varying vec2 uv;\n"
            + "varying vec2 grainAt;\n"
            + "const float ASPECT = 1.7778;\n"
            + "vec4 finish(vec3 s) {\n"
            // Roll off highlights instead of clipping them
            + "  vec3 c = light * (1.0 - exp(-s * 1.2143));\n"
            // A little noise hides banding in the dark areas
            + "  return vec4(c + (texture2D(grain, grainAt).r - 0.5) / 255.0, 1.0);\n"
            + "}\n";

    private static final String[] FRAGMENT = {
            // Ribbons: two bands of light with waves travelling along them.
            // p: 0-3 the long and short wave in each ribbon, 4-5 their bright patches, 6-7 how high each sits
            ""
            // Sharp above, long soft falloff below, like a fold of silk
            + "float ribbon(float d, float len) {\n"
            + "  return d < 0.0 ? exp(d / 0.035) : exp(-d / len * 2.2);\n"
            + "}\n"
            + "float line(float d) {\n"
            + "  float x = d / 0.022;\n"
            + "  return exp(-x * x);\n"
            + "}\n"
            + "void main() {\n"
            + "  float u = uv.x, v = uv.y;\n"
            + "  float a = p[6] + 0.17 * sin(u * 3.4 + p[0]) + 0.05 * sin(u * 8.3 + p[1]);\n"
            + "  float b = p[7] + 0.17 * sin(u * 2.9 + p[2]) + 0.05 * sin(u * 7.1 + p[3]);\n"
            + "  float ga = sin(u * 2.3 + p[4]);\n"
            + "  float gb = sin(u * 2.6 + p[5]);\n"
            + "  ga = 0.35 + 0.65 * ga * ga;\n"
            + "  gb = 0.30 + 0.70 * gb * gb;\n"
            + "  float r1 = ribbon(v - a, 0.30) * ga;\n"
            + "  float r2 = ribbon(v - b, 0.34) * gb;\n"
            + "  float e = (line(v - a) * ga + 0.8 * line(v - b) * gb) * 0.55;\n"
            // Keep the top right dark, behind the buttons
            + "  float shade = 1.0 - 0.55 * smoothstep(0.45, 0.85, u) * smoothstep(0.0, 1.0, (0.32 - v) / 0.25);\n"
            + "  gl_FragColor = finish(base + (one * r1 + two * r2 + edge * e) * shade);\n"
            + "}\n",

            // Glow: soft pools of color that drift and merge.
            // p: 0-9 where the five pools are, 10-13 the waves that bend them out of round
            ""
            + "float pool(vec2 q, vec2 c, float size) {\n"
            + "  vec2 d = q - c;\n"
            + "  return exp(-dot(d, d) / (size * size));\n"
            + "}\n"
            + "void main() {\n"
            + "  vec2 q = vec2(uv.x * ASPECT, uv.y);\n"
            + "  q += 0.10 * vec2(sin(q.y * 2.3 + p[10]) + 0.5 * sin(q.y * 4.1 + p[11]),\n"
            + "                   sin(q.x * 1.9 + p[12]) + 0.5 * sin(q.x * 3.7 + p[13]));\n"
            + "  vec3 s = base;\n"
            + "  s += one * 0.85 * pool(q, vec2(p[0], p[1]), 0.48);\n"
            + "  s += two * 0.80 * pool(q, vec2(p[2], p[3]), 0.52);\n"
            + "  s += mix(one, two, 0.5) * 0.55 * pool(q, vec2(p[4], p[5]), 0.40);\n"
            + "  s += edge * 0.38 * pool(q, vec2(p[6], p[7]), 0.26);\n"
            + "  s += edge * 0.30 * pool(q, vec2(p[8], p[9]), 0.30);\n"
            + "  gl_FragColor = finish(s);\n"
            + "}\n",

            // Contours: the contour lines of a landscape made of four slow waves.
            // p: 0-3 how far along each wave is, 4 the height of one pixel
            ""
            + "void main() {\n"
            + "  vec2 q = vec2(uv.x * ASPECT, uv.y);\n"
            // h is the height here and g the slope, which says how far away the nearest line is
            + "  float h = 0.0; vec2 g = vec2(0.0); float a; vec2 d;\n"
            + "  d = vec2(0.80, 0.60);  a = dot(q, d) * 2.1 + p[0]; h += 1.00 * sin(a); g += 1.00 * cos(a) * 2.1 * d;\n"
            + "  d = vec2(-0.55, 0.83); a = dot(q, d) * 3.3 + p[1]; h += 0.70 * sin(a); g += 0.70 * cos(a) * 3.3 * d;\n"
            + "  d = vec2(0.25, -0.97); a = dot(q, d) * 4.7 + p[2]; h += 0.45 * sin(a); g += 0.45 * cos(a) * 4.7 * d;\n"
            + "  d = vec2(0.98, 0.17);  a = dot(q, d) * 1.3 + p[3]; h += 1.20 * sin(a); g += 1.20 * cos(a) * 1.3 * d;\n"
            + "  float v = h * 4.0;\n" // four lines per unit of height
            + "  float dist = abs(fract(v - 0.5) - 0.5) / (length(g) * 4.0 + 0.08);\n"
            + "  float line = 1.0 - smoothstep(1.0 * p[4], 3.2 * p[4], dist);\n"
            + "  float major = 1.0 - step(0.5, mod(floor(v + 0.5), 4.0));\n" // every fourth line is brighter
            + "  float high = 0.5 + 0.5 * h / 3.35;\n"
            + "  vec3 tint = mix(one, two, high);\n"
            + "  vec3 s = base + tint * (0.05 + 0.22 * high * high);\n"
            + "  s += line * mix(tint * 0.55, edge * 0.75, major);\n"
            + "  gl_FragColor = finish(s);\n"
            + "}\n",

            // Life: Conway's game, seen from straight above. Each cell is a square of neon tube.
            // was and now hold the last generation and this one: a cell's color, and how much is
            // left of one that died. wasGlow and nowGlow are the same, spread out.
            // p: 0 how far from one to the other, 1-2 how far the board has slid, 3 the size of a
            // pixel in cells
            ""
            + "uniform sampler2D was, now, wasGlow, nowGlow;\n"
            + "void main() {\n"
            + "  vec2 g = vec2(uv.x, uv.y / ASPECT) * 64.0 + vec2(p[1], p[2]);\n"
            + "  vec2 in1 = fract(g) - 0.5, at = (floor(g) + 0.5) / 64.0;\n"
            + "  vec4 a = texture2D(was, at), b = texture2D(now, at);\n"
            // Cells fade and grow in as they're born, and go the other way as they die
            + "  float here = mix(step(0.004, a.r + a.g + a.b), step(0.004, b.r + b.g + b.b), p[0]);\n"
            + "  vec3 c = mix(a.rgb, b.rgb, p[0]);\n"
            + "  float px = p[3], w = 0.030 + px;\n"
            + "  float out1 = max(abs(in1.x), abs(in1.y));\n"
            + "  float d = out1 - 0.37 * (0.55 + 0.45 * here);\n"
            // The tube is a thin hot line with a soft glow round it, and a little light inside
            + "  float tube = exp(-d * d / (w * w)) * 1.25 + exp(-d * d / 0.010) * 0.22\n"
            + "      + (1.0 - smoothstep(-px, px, d)) * 0.22;\n"
            + "  vec3 s = vec3(0.004, 0.004, 0.013) + c * tube;\n"
            // Where one died, its outline hangs on for a moment
            + "  d = out1 - 0.37;\n"
            + "  s += vec3(0.40, 0.10, 0.85) * mix(a.a, b.a, p[0]) * exp(-d * d / (w * w)) * 0.30;\n"
            // The board's grid, barely there, and everyone's glow
            + "  s += vec3(0.05, 0.07, 0.22) * (1.0 - smoothstep(0.0, px * 1.5, 0.5 - out1)) * 0.30;\n"
            + "  s += mix(texture2D(wasGlow, g / 64.0).rgb, texture2D(nowGlow, g / 64.0).rgb, p[0]) * 0.75;\n"
            + "  vec2 v = uv - 0.5;\n"
            + "  s *= 1.0 - 0.9 * dot(v, v);\n"
            + "  gl_FragColor = finish(s);\n"
            + "}\n",

            // Caustics: under the sea. Light ripples over the sea bed, with open water above it
            // and shafts of light coming down. The light itself is drawn by WATER_VERTEX.
            // p: 0 how far the swimmer has got, 4-5 where dead ahead is on screen, 9-10 which
            // shafts are lit
            ""
            + "uniform sampler2D ripples;\n"
            + "float n(vec2 c) {\n"
            + "  vec2 f = fract(c);\n"
            + "  return texture2D(noise, (floor(c) + f * f * (3.0 - 2.0 * f) + 0.5) / 64.0).r;\n"
            + "}\n"
            + "void main() {\n"
            // Where this is relative to dead ahead
            + "  vec2 c = vec2((uv.x * 2.0 - 1.0 - p[4]) * ASPECT, 1.0 - uv.y * 2.0 - p[5]);\n"
            + "  vec3 deep = vec3(0.008, 0.105, 0.200);\n"
            // The sea bed, half a unit below the eye: how far ahead this bit of it is, and where on it
            + "  float z = 0.30 / max(-c.y, 0.004);\n"
            + "  vec2 at = vec2(c.x * z / 0.6, z + p[0]);\n"
            // The light on it, and the same again much bigger and fainter, as from a longer swell
            + "  vec3 lit = texture2D(ripples, at * 1.5, 0.8).rgb + 0.5 * texture2D(ripples, at * 0.47 + 0.31, 0.8).rgb;\n"
            // Sand, combed into long ripples by the current
            + "  float sand = 0.60 + 0.40 * n(vec2(at.x * 2.0 + 0.3 * sin(at.y * 3.0), at.y * 6.0));\n"
            + "  vec3 bed = vec3(0.27, 0.56, 0.55) * sand * (0.32 + 2.0 * lit);\n"
            // Water hides whatever is far off
            + "  bed = mix(deep, bed, exp(-z * 0.24));\n"
            // Open water above it, brighter towards the surface and brightest towards the sun
            + "  vec2 sun = c - vec2(0.55, 1.25);\n"
            + "  vec3 top = deep + vec3(0.02, 0.26, 0.30) * smoothstep(0.0, 1.3, c.y)\n"
            + "      + vec3(0.10, 0.34, 0.34) * exp(-dot(sun, sun) * 0.9) * smoothstep(0.0, 0.5, c.y);\n"
            + "  vec3 s = mix(bed, top, step(0.0, c.y));\n"
            // Shafts of light from the surface. They fan out from the sun, somewhere above the screen,
            // and a line across the light on the sea bed says which are bright.
            + "  float fan = (c.x - 0.55) / (2.4 - c.y);\n"
            + "  float shaft = texture2D(ripples, vec2(fan * 0.8, p[9]), 1.5).g * texture2D(ripples, vec2(fan * 0.31 + 0.5, p[10]), 1.0).g;\n"
            + "  s += vec3(0.20, 0.62, 0.70) * shaft * (0.15 + 0.85 * smoothstep(-0.9, 0.9, c.y)) * 3.2;\n"
            + "  gl_FragColor = finish(s);\n"
            + "}\n",

            // Fireplace: a log fire in the dark, with embers under it and its glow on the ground.
            // The flames are drawn by FLAME_FRAGMENT, and this puts them in place.
            // p: 6 a slow clock for the embers
            ""
            + "uniform sampler2D flames;\n"
            + "float n(vec2 c) {\n"
            + "  vec2 f = fract(c);\n"
            + "  return texture2D(noise, (floor(c) + f * f * (3.0 - 2.0 * f) + 0.5) / 64.0).r;\n"
            + "}\n"
            // Noise with no squares showing: three looks at the texture, each bigger and turned another way
            + "float soft(vec2 c) {\n"
            + "  return (texture2D(noise, c / 64.0).r\n"
            + "      + texture2D(noise, vec2(c.x * 0.8 - c.y * 0.6, c.x * 0.6 + c.y * 0.8) * 1.7 / 64.0 + 0.37).r * 0.6\n"
            + "      + texture2D(noise, vec2(c.x * 0.6 + c.y * 0.8, c.y * 0.6 - c.x * 0.8) * 3.1 / 64.0 + 0.71).r * 0.35) / 1.95;\n"
            + "}\n"
            // A log from a to b. Charred, lit along its top by the flames, with embers glowing where it's
            // burned through.
            + "vec4 wood(vec2 pt, vec2 a, vec2 b, float r, float seed, vec3 fire) {\n"
            + "  vec2 ba = b - a, pa = pt - a;\n"
            + "  float h = clamp(dot(pa, ba) / dot(ba, ba), 0.0, 1.0);\n"
            + "  vec2 off = pa - ba * h;\n"
            + "  float d = length(off);\n"
            + "  float l = length(ba);\n"
            // Not quite straight sided
            + "  r *= 0.86 + 0.28 * n(vec2(h * l * 5.0 + seed, seed));\n"
            + "  if (d > r) return vec4(0.0);\n"
            + "  float across = dot(off, vec2(-ba.y, ba.x)) * sign(ba.x) / (l * r);\n"
            // Where on the log this is, in the same units as the screen
            + "  vec2 on = vec2(h * l, across * r) + seed;\n"
            // Bark, with its grain running along the log
            + "  float bark = smoothstep(0.25, 0.75, soft(on * vec2(40.0, 110.0)));\n"
            // Patches that have burned through to embers, mostly underneath
            + "  float burnt = smoothstep(0.62, 0.76, soft(on * vec2(14.0, 30.0) + 9.0) - 0.10 * across);\n"
            + "  float round = sqrt(max(1.0 - across * across, 0.0));\n"
            + "  vec3 col = vec3(0.040, 0.027, 0.022) * (0.35 + 1.3 * bark) * (0.25 + 0.75 * round);\n"
            + "  col += fire * vec3(0.30, 0.17, 0.10) * (0.3 + 1.4 * bark) * round * smoothstep(-0.3, 1.0, across) * 0.09;\n"
            + "  col += fire * vec3(0.9, 0.50, 0.25) * smoothstep(0.35, 1.0, across) * round * (0.5 + bark) * 0.07;\n"
            + "  col += vec3(1.5, 0.34, 0.04) * burnt * (0.25 + 0.9 * texture2D(noise, vec2(on.x * 5.0, p[6] * 3.0) / 64.0).r)\n"
            + "      * (0.35 + 0.9 * bark) * round * 0.8;\n"
            + "  return vec4(col, smoothstep(r, r - 0.008, d));\n"
            + "}\n"
            // How much of the fire's light a log keeps off the ground at pt. It rests on the ground at a.
            + "float under(vec2 pt, vec2 a, vec2 b, float r) {\n"
            + "  vec2 ba = b - a, pa = pt + vec2(0.0, r + 0.02) - a;\n"
            + "  float h = clamp(dot(pa, ba) / dot(ba, ba), 0.0, 1.0);\n"
            + "  return smoothstep(r + 0.08, r * 0.3, length((pa - ba * h) * vec2(1.0, 1.7))) * (1.0 - h);\n"
            + "}\n"
            + "void main() {\n"
            // Where this is, from an eye a little above the middle of the screen
            + "  vec2 c = vec2((uv.x * 2.0 - 1.0) * ASPECT, 0.8 - uv.y * 2.0);\n"
            + "  const float BASE = -0.75;\n"
            // The fire is drawn bigger than it was first laid out, about the middle of its base
            + "  vec2 c0 = c;\n"
            + "  c = vec2(c.x, c.y - BASE) / 1.4 + vec2(0.0, BASE);\n"
            // The fire's light, taken from how much flame there is right now so everything flickers with it
            + "  vec3 fire = min(texture2D(flames, vec2(0.5, 0.35), 9.0).rgb * 5.0, vec3(1.0, 0.6, 0.3)) + vec3(0.10, 0.03, 0.01);\n"
            // Where in the fire's own picture this is
            + "  vec2 in1 = vec2((c.x + 0.95) / 1.9, (c.y - BASE + 0.05) / 1.5);\n"
            // Darkness, with the air around the fire glowing: widely and faintly, and brightly close in
            + "  vec2 from = (c0 - vec2(0.0, BASE + 0.40)) * vec2(0.50, 0.70);\n"
            + "  vec3 s = vec3(0.010, 0.005, 0.004) + fire * vec3(0.55, 0.20, 0.07) * exp(-dot(from, from) * 1.3) * 0.15;\n"
            // The picture's bottom edge is the base of the fire, and nothing glows below that
            + "  s += (texture2D(flames, in1, 6.0).rgb * 0.40 + texture2D(flames, in1, 4.0).rgb * 0.16) * smoothstep(-0.06, 0.10, in1.y);\n"
            // The ground, seen nearly edge on, so the light on it is a wide, shallow pool. It falls off
            // with distance from the fire, and the logs keep it off the ground beside them.
            + "  float ground = smoothstep(0.0, 0.16, BASE + 0.16 - c.y);\n"
            + "  vec2 away = vec2(c.x, (c.y - BASE + 0.02) * 3.2);\n"
            + "  float shade = 1.0 - 0.85 * max(under(c, vec2(-0.52, BASE - 0.05), vec2(0.10, BASE + 0.15), 0.065),\n"
            + "      under(c, vec2(0.56, BASE - 0.04), vec2(-0.02, BASE + 0.13), 0.060));\n"
            + "  s += fire * vec3(0.50, 0.19, 0.06) * ground * shade * (0.70 + 0.60 * soft(c * vec2(14.0, 46.0)))\n"
            + "      / (1.0 + 5.0 * dot(away, away)) * 0.42;\n"
            + "  vec4 logAt = wood(c, vec2(-0.47, BASE + 0.05), vec2(0.50, BASE + 0.09), 0.085, 1.0, fire);\n"
            + "  s = mix(s, logAt.rgb, logAt.a);\n"
            // The flames hide what's behind them where they're thick
            + "  vec3 flame = texture2D(flames, in1).rgb / 0.65 * smoothstep(0.0, 0.07, in1.y);\n"
            + "  s = s * (1.0 - clamp(flame.r * 0.75, 0.0, 1.0)) + flame;\n"
            // Embers heaped under where the logs cross, each lump glowing at its own pace
            + "  vec2 heap = (c - vec2(0.03, BASE - 0.01)) / vec2(0.34, 0.085);\n"
            + "  float bed = smoothstep(1.0, 0.25, dot(heap, heap));\n"
            + "  if (bed > 0.0) {\n"
            + "    float lump = smoothstep(0.44, 0.62, soft(c * vec2(40.0, 72.0)));\n"
            + "    s = mix(s, vec3(0.030, 0.012, 0.008), bed * 0.8);\n"
            + "    s += vec3(1.5, 0.34, 0.04) * lump * (0.30 + 0.80 * texture2D(noise, vec2(c.x * 9.0 + 5.0, c.y * 7.0 + p[6] * 3.0) / 64.0).r) * bed * 1.3;\n"
            + "  }\n"
            + "  logAt = wood(c, vec2(-0.52, BASE - 0.05), vec2(0.10, BASE + 0.15), 0.065, 5.0, fire);\n"
            + "  s = mix(s, logAt.rgb, logAt.a);\n"
            + "  logAt = wood(c, vec2(0.56, BASE - 0.04), vec2(-0.02, BASE + 0.13), 0.060, 9.0, fire);\n"
            + "  s = mix(s, logAt.rgb, logAt.a);\n"
            // Smaller flames in front of the logs: the same picture again, squeezed
            + "  vec2 in2 = vec2(0.5 + (in1.x - 0.5) * 1.6 + 0.11, (c.y - BASE + 0.02) / 0.80);\n"
            + "  s += texture2D(flames, in2).rgb / 0.65 * smoothstep(0.0, 0.30, in2.y) * step(in2.y, 1.0) * 0.55;\n"
            + "  gl_FragColor = finish(s);\n"
            + "}\n",

            // Galaxy: only what's too far away to ever get closer. The rest is a scene, see below.
            // p: 2-3 how far the ship has rolled, 4-5 where dead ahead is on screen
            ""
            + "float n(vec2 c) {\n"
            + "  vec2 f = fract(c);\n"
            + "  return texture2D(noise, (floor(c) + f * f * (3.0 - 2.0 * f) + 0.5) / 64.0).r;\n"
            + "}\n"
            + "void main() {\n"
            // Where this is relative to dead ahead, turned so the galaxy's disc lies level
            + "  vec2 c = vec2((uv.x * 2.0 - 1.0 - p[4]) * ASPECT, 1.0 - uv.y * 2.0 - p[5]);\n"
            + "  vec2 b = vec2(p[2] * c.x + p[3] * c.y, p[2] * c.y - p[3] * c.x);\n"
            + "  float mottle = n(b * 2.1 + 7.0);\n"
            // The disc seen edge on from inside it: a band of light, with haze either side
            + "  float band = exp(-b.y * b.y / 0.016), haze = exp(-b.y * b.y / 0.20);\n"
            // And the bulge at its center, dead ahead
            + "  float core = exp(-(b.x * b.x / 0.50 + b.y * b.y / 0.050));\n"
            + "  vec3 s = vec3(0.006, 0.010, 0.030) + vec3(0.020, 0.008, 0.045) * mottle;\n"
            + "  s += vec3(0.030, 0.060, 0.22) * haze * (0.5 + mottle);\n"
            + "  s += vec3(0.20, 0.28, 0.62) * band * (0.25 + 0.9 * mottle);\n"
            + "  s += vec3(1.0, 0.66, 0.34) * core * (0.45 + 0.5 * mottle);\n"
            + "  gl_FragColor = finish(s);\n"
            + "}\n",
    };

    // Galaxy is a scene: clouds of gas, lanes of dust and stars set out along a galaxy's disc,
    // with the ship flying through just above the middle of it. Everything comes round again once
    // it's behind the ship, so the flight never ends.
    // p: 0 how far the ship has got through the clouds and 1 through the stars, 2-3 how far it
    // has rolled, 4-5 where dead ahead is on screen, 6 the size of a pixel, 7 how long a streak
    // the stars leave, 8 a clock for their twinkling
    private static final int GAS_CLOUDS = 620, DUST_CLOUDS = 260, FIXED = 4500, FLY = 8500;
    // The clouds are soft, so they're drawn small and stretched over the screen
    private static final int PUFFS = 1024, CLOUDS_W = 480, CLOUDS_H = 270;
    // How fast the ship goes. The stars are in view for 2.5 of these and the clouds for 5.
    private static final double GALAXY_SPEED = 0.13;
    // How far below the ship the middle of the disc is, so it looks down on the dust
    private static final float BELOW = 0.13f;
    // The colors of gas: red, green, blue, how bright, and how many in a hundred are this color
    private static final float[][] GAS = {{0.16f, 0.32f, 1.0f, 0.50f, 30}, {0.42f, 0.26f, 0.95f, 0.45f, 18},
            {0.62f, 0.74f, 1.0f, 0.50f, 26}, {1.0f, 0.68f, 0.36f, 0.45f, 19}, {1.0f, 0.24f, 0.40f, 0.60f, 7}};

    // Twelve pictures of clouds, painted once. Every cloud in the scene is one of them.
    private static final String PUFF_FRAGMENT = ""
            + "float n(vec2 c) {\n"
            + "  vec2 f = fract(c);\n"
            + "  return texture2D(noise, (floor(c) + f * f * (3.0 - 2.0 * f) + 0.5) / 64.0).r;\n"
            + "}\n"
            // Noise with finer noise layered on top, which is what clouds of gas look like
            + "float billow(vec2 c) {\n"
            + "  float s = 0.0, a = 0.5;\n"
            + "  for (int i = 0; i < 5; i++) {\n"
            + "    s += a * n(c);\n"
            + "    c = c * 2.03 + vec2(17.3, 9.1);\n"
            + "    a *= 0.5;\n"
            + "  }\n"
            + "  return s;\n"
            + "}\n"
            // One cloud, thick in the middle and gone by the edge of its square. where moves it to a
            // different patch of noise, so each comes out a different shape.
            + "float puff(vec2 l, float where) {\n"
            + "  vec2 w = l * 1.3 + where;\n"
            + "  vec2 bend = vec2(billow(w + 3.0), billow(w + 41.0)) - 0.48;\n"
            + "  float r = length(l + bend * 1.1);\n"
            + "  float fall = clamp(1.0 - r * 1.2, 0.0, 1.0);\n"
            + "  fall = fall * fall * (3.0 - 2.0 * fall);\n"
            + "  float body = billow(w * 1.6 + bend * 1.4);\n"
            + "  float wisp = 1.0 - abs(2.0 * n((w + bend * 1.7) * 3.1) - 1.0);\n"
            + "  float thick = fall * (0.10 + 3.3 * body * body + 0.9 * wisp * wisp * body);\n"
            + "  float edge = max(abs(l.x), abs(l.y));\n"
            + "  return clamp(thick, 0.0, 1.0) * smoothstep(1.0, 0.86, edge);\n"
            + "}\n"
            + "void main() {\n"
            // Four squares, and a different cloud in each of red, green and blue: twelve in all
            + "  vec2 square = floor(uv * 2.0);\n"
            + "  vec2 l = fract(uv * 2.0) * 2.0 - 1.0;\n"
            + "  float where = (square.x + square.y * 2.0) * 13.7;\n"
            + "  gl_FragColor = vec4(puff(l, where + 1.0), puff(l, where + 5.3), puff(l, where + 9.1), 1.0);\n"
            + "}\n";

    // One cloud. cloud: where it is and how big. look: which corner of it this is, how far it's
    // turned and which picture it uses. paint: its color, and how much it hides what's behind.
    private static final String CLOUD_VERTEX = ""
            + "attribute vec4 cloud;\n"
            + "attribute vec4 look;\n"
            + "attribute vec4 paint;\n"
            + "uniform float p[16];\n"
            + "uniform float light;\n"
            + "varying vec2 at;\n"
            + "varying vec4 tint;\n"
            + "varying vec3 pick;\n"
            + "const float ASPECT = 1.7778;\n"
            + "void main() {\n"
            // How far ahead the cloud is: 1 where they come into view, 0 as the ship goes through
            + "  float z = fract(cloud.z - p[0]);\n"
            + "  float depth = 0.10 + z * 5.0;\n"
            // Each is a flat picture facing the ship, turned and stretched its own way
            + "  float c = cos(look.z), s = sin(look.z);\n"
            + "  vec2 corner = look.xy * cloud.w * vec2(paint.a > 0.5 ? 1.9 : 1.25, 1.0);\n"
            + "  vec2 world = cloud.xy + vec2(c * corner.x - s * corner.y, s * corner.x + c * corner.y);\n"
            + "  vec2 pt = world * (0.6 / depth);\n"
            + "  pt = vec2(p[2] * pt.x - p[3] * pt.y, p[3] * pt.x + p[2] * pt.y);\n"
            + "  float which = mod(look.w, 4.0), layer = floor(look.w / 4.0);\n"
            + "  at = (vec2(mod(which, 2.0), floor(which / 2.0)) + look.xy * 0.5 + 0.5) * 0.5;\n"
            + "  pick = vec3(float(layer < 0.5), float(layer > 0.5 && layer < 1.5), float(layer > 1.5));\n"
            // They come out of the haze far off, and thin out as the ship reaches them
            + "  float fade = smoothstep(1.0, 0.78, z) * smoothstep(0.12, 0.85, depth) * mix(1.0, 0.6, z);\n"
            // Far ahead is the middle of the galaxy, and what's in front of it catches its gold light
            + "  vec3 lit = paint.a > 0.5 ? paint.rgb : mix(paint.rgb, vec3(1.0, 0.66, 0.34) * dot(paint.rgb, vec3(0.45)), z * z * 0.85);\n"
            + "  tint = vec4(lit * light, paint.a) * fade;\n"
            // One that's faded right out isn't worth drawing, so it's shrunk to nothing
            + "  gl_Position = vec4(pt.x / ASPECT + p[4], pt.y + p[5], 0.0, 1.0) * step(0.004, fade);\n"
            + "}\n";

    private static final String CLOUD_FRAGMENT = ""
            + "precision mediump float;\n"
            + "uniform sampler2D puffs;\n"
            + "varying vec2 at;\n"
            + "varying vec4 tint;\n"
            + "varying vec3 pick;\n"
            + "void main() {\n"
            + "  gl_FragColor = tint * dot(texture2D(puffs, at).rgb, pick);\n"
            + "}\n";

    // Lays the picture of the clouds over the screen
    private static final String BLEND_FRAGMENT = ""
            + "uniform sampler2D clouds;\n"
            + "void main() {\n"
            + "  gl_FragColor = texture2D(clouds, vec2(uv.x, 1.0 - uv.y));\n"
            + "}\n";

    // One star. star: where it is and a random number, with 2 for how far ahead meaning it's
    // one of the fixed ones. corner: which corner of its streak this is.
    private static final String STAR_VERTEX = ""
            + "attribute vec4 star;\n"
            + "attribute vec2 corner;\n"
            + "uniform float p[16];\n"
            + "uniform float light;\n"
            + "uniform vec3 wash;\n"
            + "varying vec3 tint;\n"
            + "varying vec2 at;\n"
            + "varying float len;\n"
            + "const float ASPECT = 1.7778;\n"
            + "void main() {\n"
            + "  float r1 = fract(star.w * 17.0), r2 = fract(star.w * 53.0);\n"
            // Most are blue-white, some warm, a few plain white
            + "  vec3 hue = mix(vec3(0.62, 0.76, 1.0), vec3(1.0, 0.80, 0.58), step(0.72, r2));\n"
            + "  hue = mix(hue, vec3(1.0), step(0.90, r2));\n"
            + "  vec2 head, tail;\n"
            + "  float b, r;\n"
            + "  if (star.z > 1.5) {\n"
            // Too far away to ever get closer. These only turn with the ship.
            + "    head = tail = star.xy;\n"
            + "    r = p[6] * (1.0 + 2.2 * r1 * r1 * r1);\n"
            // Each one twinkles a little, at its own pace
            + "    b = (0.20 + 0.9 * r1 * r1) * (0.85 + 0.15 * sin(p[8] * (1.0 + 2.0 * r2) + star.w * 90.0));\n"
            + "  } else {\n"
            // How far ahead the star is: 1 where they come into view, 0 as they pass the window
            + "    float z = fract(star.z - p[1]);\n"
            + "    float depth = 0.03 + z * 2.5;\n"
            // Where it is now, and where it was a moment ago. The streak joins the two.
            + "    head = star.xy * (0.6 / depth);\n"
            + "    tail = star.xy * (0.6 / (depth + p[7]));\n"
            + "    float big = step(0.955, star.w);\n"
            + "    r = p[6] * (1.1 + 1.2 * r1 * r1 + 1.9 * (1.0 - z) * (1.0 - z)) * (1.0 + 1.4 * big);\n"
            + "    b = smoothstep(1.0, 0.85, z) * (0.34 + 1.0 * (1.0 - z) * (1.0 - z)) * (0.45 + 0.75 * r1) * (1.0 + 0.8 * big);\n"
            + "  }\n"
            + "  vec2 along = head - tail;\n"
            + "  float l = length(along);\n"
            + "  vec2 dir = l > 0.00001 ? along / l : vec2(1.0, 0.0);\n"
            + "  vec2 pt = mix(tail, head, corner.x * 0.5 + 0.5) + dir * corner.x * r + vec2(-dir.y, dir.x) * corner.y * r;\n"
            + "  pt = vec2(p[2] * pt.x - p[3] * pt.y, p[3] * pt.x + p[2] * pt.y);\n"
            + "  len = l / r;\n"
            + "  at = vec2((corner.x * 0.5 + 0.5) * (len + 2.0) - 1.0, corner.y);\n"
            // A long streak is the same light spread thinner
            + "  tint = hue * wash * b * light / (1.0 + 0.05 * len);\n"
            + "  gl_Position = vec4(pt.x / ASPECT + p[4], pt.y + p[5], 0.0, 1.0);\n"
            + "}\n";

    private static final String STAR_FRAGMENT = ""
            + "precision mediump float;\n"
            + "varying vec3 tint;\n"
            + "varying vec2 at;\n"
            + "varying float len;\n"
            + "void main() {\n"
            + "  float x = at.x - clamp(at.x, 0.0, len);\n"
            + "  float d2 = x * x + at.y * at.y;\n"
            + "  float far = clamp(at.x / max(len, 0.001), 0.0, 1.0);\n"
            + "  gl_FragColor = vec4(tint * (exp(-d2 * 7.0) + 0.22 * exp(-d2 * 2.4)) * (0.15 + 0.85 * far * far), 1.0);\n"
            + "}\n";

    // Light on the floor of a pool. A flat sheet of light goes through the water's surface, and
    // each corner of each triangle lands wherever the waves above it send it.
    // w: how far along each wave is
    private static final String WATER_VERTEX = ""
            + "attribute vec2 pos;\n"
            + "uniform float w[10];\n"
            + "uniform float bend;\n"
            + "varying float bright;\n"
            // One wave on the surface: adds its slope to g and its curvature to c (xx, yy, xy)
            + "void wave(vec2 q, vec2 k, float amp, float phase, inout vec2 g, inout vec3 c) {\n"
            + "  k *= 6.2832;\n"
            + "  float a = dot(q, k) + phase;\n"
            + "  g += amp * cos(a) * k;\n"
            + "  float s = -amp * sin(a);\n"
            + "  c += s * vec3(k.x * k.x, k.y * k.y, k.x * k.y);\n"
            + "}\n"
            + "void main() {\n"
            // The sheet of light before it meets the water. Every wave fits a whole number of times
            // across the picture, so the picture can be laid side by side with itself.
            + "  vec2 g = vec2(0.0);\n"
            + "  vec3 c = vec3(0.0);\n"
            + "  wave(pos, vec2(1.0, 1.0), 0.0063, w[0], g, c);\n"
            + "  wave(pos, vec2(-1.0, 2.0), 0.0030, w[1], g, c);\n"
            + "  wave(pos, vec2(2.0, -1.0), 0.0030, w[2], g, c);\n"
            + "  wave(pos, vec2(-2.0, -2.0), 0.0021, w[3], g, c);\n"
            + "  wave(pos, vec2(1.0, 3.0), 0.0018, w[4], g, c);\n"
            + "  wave(pos, vec2(3.0, 1.0), 0.0018, w[5], g, c);\n"
            + "  wave(pos, vec2(-2.0, 3.0), 0.0014, w[6], g, c);\n"
            + "  wave(pos, vec2(3.0, -2.0), 0.0014, w[7], g, c);\n"
            + "  wave(pos, vec2(-4.0, -1.0), 0.00104, w[8], g, c);\n"
            + "  wave(pos, vec2(1.0, -4.0), 0.00104, w[9], g, c);\n"
            // Each ray is bent by the slope of the water where it goes in
            + "  vec2 landed = pos + bend * g;\n"
            // Where the rays crowd together the floor is brighter, by exactly how much they were squeezed
            + "  float squeeze = (1.0 + bend * c.x) * (1.0 + bend * c.y) - bend * bend * c.z * c.z;\n"
            + "  bright = 1.0 / max(abs(squeeze), 0.07);\n"
            + "  gl_Position = vec4(landed * 2.0 - 1.0, 0.0, 1.0);\n"
            + "}\n";

    private static final String WATER_FRAGMENT = ""
            + "precision mediump float;\n"
            + "uniform vec3 tint;\n"
            + "varying float bright;\n"
            + "void main() {\n"
            + "  gl_FragColor = vec4(tint * bright, 1.0);\n"
            + "}\n";

    // The flames, in a picture of just the part of the screen the fire is in.
    // p: 0-2 how far the coarse, medium and fine turbulence has risen, 4 its sideways drift,
    // 6 a slow clock for the fire's height
    private static final String FLAME_FRAGMENT = ""
            + "float n(vec2 c) {\n"
            + "  vec2 f = fract(c);\n"
            + "  return texture2D(noise, (floor(c) + f * f * (3.0 - 2.0 * f) + 0.5) / 64.0).r;\n"
            + "}\n"
            // Noise with finer noise layered on top, like the billows in smoke
            + "float billow(vec2 c) {\n"
            + "  return 0.5 * n(c) + 0.25 * n(c * 2.0 + 7.0) + 0.125 * n(c * 4.0 + 19.0) + 0.0625 * n(c * 8.0 + 3.0);\n"
            + "}\n"
            + "void main() {\n"
            // This picture is only the part of the screen the fire is in
            + "  float x = uv.x * 0.95 + 0.4, y = max((1.0 - uv.y) * 0.75 - 0.025, 0.0);\n"
            // Rising air pushes the flames about, more so the higher up they are
            + "  vec2 push = vec2(billow(vec2(x * 1.8 + p[4], y * 1.3 - p[0])),\n"
            + "      billow(vec2(x * 1.8 + 31.0 - p[4], y * 1.3 - p[0] + 17.0))) - 0.47;\n"
            + "  vec2 at = vec2(x + push.x * (0.05 + 0.55 * y), y + push.y * 0.22 * y);\n"
            // How high the fire reaches here. It's a mound, tallest over the middle of the logs, and
            // taller in some places than others in a way that shifts about slowly.
            + "  float across = (uv.x - 0.5) / 0.43;\n"
            + "  float mound = clamp(1.0 - across * across, 0.0, 1.0);\n"
            + "  float tall = (0.20 + 0.58 * n(vec2(x * 1.1, p[6])) * n(vec2(x * 2.7 + 9.0, p[6] * 1.7 + 4.0))) * mound * (0.45 + 0.55 * mound);\n"
            + "  float high = at.y / max(tall, 0.001);\n"
            // Turbulence streaming upward, stretched tall, with thin licks riding on it
            + "  float body = billow(vec2(at.x * 5.0, at.y * 1.7 - p[1]));\n"
            + "  float lick = 1.0 - abs(2.0 * n(vec2(at.x * 14.0, at.y * 2.6 - p[2])) - 1.0);\n"
            + "  float reach = body * 1.5 + lick * lick * 0.75;\n"
            // Inside the flame up to where the turbulence lets it reach, fading out fast past that
            + "  float f = clamp(1.0 - 1.9 * max(0.0, high - reach + 0.3), 0.0, 1.0) * smoothstep(0.74, 0.60, y) * smoothstep(0.0, 0.55, mound);\n"
            + "  float fine = billow(vec2(at.x * 13.0 + 5.0, at.y * 5.0 - p[2] * 1.3));\n"
            + "  float heat = f * f * (0.10 + 0.85 * body + 0.75 * fine * lick) * (1.0 - 0.3 * clamp(high, 0.0, 1.0));\n"
            // Deep red at the edges, through orange, to pale yellow where it's hottest
            + "  float h3 = heat * heat * heat;\n"
            + "  gl_FragColor = vec4(vec3(1.45 * heat, 1.15 * h3, 0.55 * h3 * h3) * 0.65, 1.0);\n"
            + "}\n";

    // One spark. spark: where along the fire it starts, how high it gets, when in the cycle it
    // sets off, and a random number. corner: which corner of its streak this is.
    // p: 7 how far through the cycle things are, 11 the size of a pixel
    private static final String SPARK_VERTEX = ""
            + "attribute vec4 spark;\n"
            + "attribute vec2 corner;\n"
            + "uniform float p[16];\n"
            + "uniform float light;\n"
            + "varying vec3 tint;\n"
            + "varying vec2 at;\n"
            + "varying float len;\n"
            + "const float ASPECT = 1.7778;\n"
            // Where the spark has got to. It goes up fast at first, slows, and sways as it goes.
            + "vec2 where(float age) {\n"
            + "  float up = spark.y * (1.0 - (1.0 - age) * (1.0 - age));\n"
            + "  float sway = 0.09 * sin(age * 9.0 + spark.w * 40.0) + 0.7 * (spark.w - 0.5);\n"
            + "  return vec2(spark.x + sway * age, 0.07 + up) * 1.4 + vec2(0.0, -0.75);\n"
            + "}\n"
            + "void main() {\n"
            + "  float age = fract(p[7] + spark.z);\n"
            // Where it is now, and where it was a moment ago. The streak joins the two.
            + "  vec2 head = where(age), tail = where(max(age - 0.010, 0.0));\n"
            + "  vec2 along = head - tail;\n"
            + "  float l = length(along);\n"
            + "  vec2 dir = l > 0.00001 ? along / l : vec2(0.0, 1.0);\n"
            + "  float r = p[11] * (1.0 + 1.3 * fract(spark.w * 17.0));\n"
            + "  vec2 pt = mix(tail, head, corner.x * 0.5 + 0.5) + dir * corner.x * r + vec2(-dir.y, dir.x) * corner.y * r;\n"
            + "  len = l / r;\n"
            + "  at = vec2((corner.x * 0.5 + 0.5) * (len + 2.0) - 1.0, corner.y);\n"
            // They cool from yellow to red as they go, and wink out
            + "  float left = 1.0 - age;\n"
            + "  tint = mix(vec3(1.0, 0.36, 0.06), vec3(1.0, 0.86, 0.50), left * left) * left * left * 2.2 * light;\n"
            + "  gl_Position = vec4(pt.x / ASPECT, pt.y + 0.2, 0.0, 1.0);\n"
            + "}\n";

    private final float light;
    private final FloatBuffer quad;
    private static final String[] UNIFORMS = {"base", "one", "two", "edge", "light", "grainScale", "p", "noise", "ripples",
            "flames", "was", "now", "wasGlow", "nowGlow"};
    private final int[] programs = new int[NAMES.length]; // 0 until built, -1 if it wouldn't build
    private final int[][] at = new int[NAMES.length][UNIFORMS.length];
    private int water; // the program for the light in Caustics. 0 until built, -1 if it wouldn't build
    private int waterW, waterBend, waterTint, ripplesInto;
    private final int[] sheet = new int[2];
    private int[] moteQuads;
    private final float[] waves = new float[WAVES.length];
    private int fire; // the program for the flames in Fireplace, likewise
    private int fireP, fireNoise, flamesInto, spark, sparkP, sparkLight;
    private int[] sparkQuads;
    private int scene; // what Galaxy needs besides its shader. 0 until made, -1 if it couldn't be
    private int blend, cloud, star, cloudsInto;
    private int blendClouds, cloudP, cloudLight, cloudPuffs, starP, starLight, starWash;
    private int[] cloudQuads, starQuads;
    private float[] cloudAhead;
    private int life; // the board in Life. 0 until there is one
    private byte[] cells = new byte[BOARD * BOARD], next = new byte[BOARD * BOARD];
    private final int[] age = new int[BOARD * BOARD], lasts = new int[BOARD * BOARD];
    private final float[] left = new float[BOARD * BOARD], lit = new float[BOARD * BOARD * 3], neon = new float[3];
    private final ByteBuffer cellBytes = ByteBuffer.allocateDirect(BOARD * BOARD * 4);
    private final ByteBuffer glowBytes = ByteBuffer.allocateDirect(BOARD * BOARD * 4);
    private final Random chance = new Random();
    private int newest; // which of each pair of Life's textures holds the latest generation
    private long generation, generationAt;
    private final float[] p = new float[16];
    private float[] palette;
    private long paletteAt;
    private int width = W, height = H;
    private volatile int style;

    /** light is 0 to 1: full strength for the home screen, dim for the screensaver. */
    Backdrop(Context c, float light) {
        super(c);
        this.light = light;
        quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 0, 0, 0);
        getHolder().setFormat(PixelFormat.RGBX_8888);
        show(saved(c));
        setRenderer(this);
    }

    /** Switch to another background, without saving it as the choice. */
    void show(int style) {
        this.style = style;
        if (FULL_SIZE[style]) getHolder().setSizeFromLayout();
        else getHolder().setFixedSize(W, H);
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        for (int i = 0; i < programs.length; i++) programs[i] = 0;
        life = 0;
        water = 0;
        fire = 0;
        star = 0;
        scene = 0;
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glEnableVertexAttribArray(0);

        // The same kind of texture twice: read as separate values, and blended between them
        random(1, 2, GLES20.GL_LINEAR);
        random(0, 1, GLES20.GL_NEAREST);
    }

    private static void random(int unit, int seed, int filter) {
        byte[] values = new byte[GRAIN * GRAIN];
        new Random(seed).nextBytes(values);
        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, GRAIN, GRAIN, 0,
                GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.wrap(values));
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int w, int h) {
        GLES20.glViewport(0, 0, w, h);
        width = w;
        height = h;
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        int style = this.style;
        if (programs[style] == 0) {
            programs[style] = build(VERTEX, SHARED + FRAGMENT[style], NAMES[style], "pos");
            for (int i = 0; i < UNIFORMS.length; i++) {
                at[style][i] = GLES20.glGetUniformLocation(programs[style], UNIFORMS[i]);
            }
        }
        int program = programs[style];
        if (program < 0) {
            // Leaves the backdrop black, which is still a usable home screen
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            return;
        }
        // Follows the TV's uptime, so nothing jumps when you come back to it
        long now = SystemClock.elapsedRealtime();
        if (palette == null || now - paletteAt > 60000) {
            paletteAt = now;
            Calendar c = Calendar.getInstance();
            palette = Sky.colors(c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f);
        }
        double t = now / 1000.0;
        switch (style) {
            case GLOW: glow(t); break;
            case CONTOURS: contours(t); break;
            case LIFE: life(t); break;
            case CAUSTICS: caustics(t); break;
            case FIREPLACE: fireplace(t); break;
            case GALAXY: galaxy(t); break;
            default: ribbons(t);
        }
        if (style == CAUSTICS) ripples();
        if (style == FIREPLACE) flames();
        if (style == GALAXY) {
            if (scene == 0) scene = scene();
            if (scene > 0) clouds();
        }
        GLES20.glUseProgram(program);
        int[] u = at[style];
        for (int i = 0; i < 4; i++) {
            GLES20.glUniform3f(u[i], palette[i * 3], palette[i * 3 + 1], palette[i * 3 + 2]);
        }
        GLES20.glUniform1f(u[4], light);
        GLES20.glUniform2f(u[5], width / (float) GRAIN, height / (float) GRAIN);
        GLES20.glUniform1fv(u[6], p.length, p, 0);
        GLES20.glUniform1i(u[7], 1);
        GLES20.glUniform1i(u[8], 4);
        GLES20.glUniform1i(u[9], 5);
        GLES20.glUniform1i(u[10], 7 - newest);
        GLES20.glUniform1i(u[11], 6 + newest);
        GLES20.glUniform1i(u[12], 9 - newest);
        GLES20.glUniform1i(u[13], 8 + newest);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        // Motes drifting in the water, and sparks off the fire
        if (style == CAUSTICS && water > 0) stars(moteQuads, 0, MOTES, 0.28f, 0.44f, 0.50f);
        if (style == FIREPLACE && fire > 0) {
            GLES20.glUseProgram(spark);
            GLES20.glUniform1fv(sparkP, p.length, p, 0);
            GLES20.glUniform1f(sparkLight, light);
            dots(sparkQuads, 0, SPARKS);
        }
        if (style == GALAXY && scene > 0) sky();
    }

    /** Everything Galaxy needs that's made once: the pictures of clouds, and where everything is. */
    private int scene() {
        int puffs = build(VERTEX, SHARED + PUFF_FRAGMENT, "Puffs", "pos");
        blend = build(VERTEX, SHARED + BLEND_FRAGMENT, "Blend", "pos");
        cloud = build(CLOUD_VERTEX, CLOUD_FRAGMENT, "Cloud", "cloud", "look", "paint");
        if (puffs < 0 || blend < 0 || cloud < 0) return -1;
        blendClouds = GLES20.glGetUniformLocation(blend, "clouds");
        cloudP = GLES20.glGetUniformLocation(cloud, "p");
        cloudLight = GLES20.glGetUniformLocation(cloud, "light");
        cloudPuffs = GLES20.glGetUniformLocation(cloud, "puffs");

        int painted = picture(2, PUFFS, PUFFS);
        cloudsInto = picture(3, CLOUDS_W, CLOUDS_H);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        if (painted == 0 || cloudsInto == 0) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            return -1;
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, painted);
        GLES20.glViewport(0, 0, PUFFS, PUFFS);
        GLES20.glUseProgram(puffs);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(puffs, "noise"), 1);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, width, height);
        GLES20.glDeleteFramebuffers(1, new int[]{painted}, 0);
        GLES20.glDeleteProgram(puffs);

        // The same scene every time, so it looks the same on the home screen and the screensaver
        Random random = new Random(7);
        int count = GAS_CLOUDS + DUST_CLOUDS;
        // Sorted by how far along they are, so they can be drawn farthest first: see clouds()
        cloudAhead = new float[count];
        for (int i = 0; i < count; i++) cloudAhead[i] = -random.nextFloat();
        Arrays.sort(cloudAhead);
        float[] rows = new float[count * 10];
        for (int i = 0; i < count; i++) {
            cloudAhead[i] = -cloudAhead[i];
            // Glowing gas and dark dust are shuffled together, so they cover each other properly
            boolean dust = random.nextInt(count) < DUST_CLOUDS;
            float x, y;
            // Keep the ship's own path clear, or it would spend its time inside clouds
            do {
                x = (random.nextFloat() * 2 - 1) * 14;
                y = bell(random) * (dust ? 0.10f : 0.34f) - BELOW;
            } while (Math.hypot(x, y * 2) < 0.30);
            float size, turn, r, g, b, hides;
            if (dust) {
                size = 0.30f + 0.55f * random.nextFloat();
                turn = (random.nextFloat() - 0.5f) * 0.7f; // lying along the disc
                r = 0.050f;
                g = 0.020f;
                b = 0.008f;
                hides = 0.85f;
            } else {
                float chance = random.nextFloat() * 100;
                int hue = 0;
                while (hue < GAS.length - 1 && chance > GAS[hue][4]) chance -= GAS[hue++][4];
                float k = GAS[hue][3] * (0.5f + 0.5f * random.nextFloat());
                // The pink ones are small and bright, like the nebulae where stars form
                size = hue == 4 ? 0.16f + 0.18f * random.nextFloat() : 0.45f + 0.85f * random.nextFloat();
                turn = random.nextFloat() * 6.2832f;
                r = GAS[hue][0] * k;
                g = GAS[hue][1] * k;
                b = GAS[hue][2] * k;
                hides = 0.42f * k;
            }
            float[] row = {x, y, cloudAhead[i], size, turn, random.nextInt(12), r, g, b, hides};
            System.arraycopy(row, 0, rows, i * 10, 10);
        }
        cloudQuads = quads(rows, 10);

        rows = new float[(FIXED + FLY) * 4];
        for (int i = 0; i < FIXED + FLY; i++) {
            float x, y, ahead;
            // More than half of each kind are gathered toward the disc. The rest are anywhere.
            if (i < FIXED) {
                x = (random.nextFloat() * 2 - 1) * 2.3f;
                y = random.nextFloat() < 0.55f ? (random.nextFloat() * 2 - 1) * 1.6f : bell(random) * 0.16f;
                ahead = 2;
            } else {
                x = (random.nextFloat() * 2 - 1) * 7.6f;
                y = (random.nextFloat() < 0.35f ? (random.nextFloat() * 2 - 1) * 4.5f : bell(random) * 0.45f) - BELOW;
                ahead = random.nextFloat();
            }
            float[] row = {x, y, ahead, random.nextFloat()};
            System.arraycopy(row, 0, rows, i * 4, 4);
        }
        starQuads = quads(rows, 4);
        return 1;
    }

    /** Roughly bell shaped, mostly within 1 of zero and never past 3. */
    private static float bell(Random random) {
        return (random.nextFloat() + random.nextFloat() + random.nextFloat() - 1.5f) * 2;
    }

    /** An empty picture to draw into instead of the screen, kept as a texture. 0 if it can't be made. */
    private static int picture(int unit, int w, int h) {
        int[] id = new int[2];
        GLES20.glGenTextures(1, id, 0);
        GLES20.glGenFramebuffers(1, id, 1);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, id[1]);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, id[0], 0);
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) return id[1];
        Log.e("Backdrop", "can't draw into a " + w + "x" + h + " picture");
        return 0;
    }

    /**
     * Turns rows of numbers into squares the GPU can draw. Each row becomes four corners, which
     * all get the row's numbers with the corner's own two (-1 or 1 each way) put in after the
     * first four. Returns the buffers holding the corners and the order to draw them in.
     */
    private static int[] quads(float[] rows, int per) {
        int count = rows.length / per;
        FloatBuffer corners = ByteBuffer.allocateDirect(count * 4 * (per + 2) * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        ShortBuffer order = ByteBuffer.allocateDirect(count * 12).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int i = 0; i < count; i++) {
            for (int k = 0; k < 4; k++) {
                corners.put(rows, i * per, 4);
                corners.put(k < 2 ? -1 : 1).put(k % 2 == 0 ? -1 : 1);
                corners.put(rows, i * per + 4, per - 4);
            }
            int a = i * 4;
            order.put((short) a).put((short) (a + 1)).put((short) (a + 2));
            order.put((short) (a + 1)).put((short) (a + 3)).put((short) (a + 2));
        }
        corners.position(0);
        order.position(0);
        int[] id = new int[2];
        GLES20.glGenBuffers(2, id, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, id[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, corners.capacity() * 4, corners, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, id[1]);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, order.capacity() * 2, order, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        return id;
    }

    /** Draws the clouds into their own picture, farthest first so that nearer ones cover them. */
    private void clouds() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, cloudsInto);
        GLES20.glViewport(0, 0, CLOUDS_W, CLOUDS_H);
        GLES20.glClearColor(0, 0, 0, 0);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(cloud);
        GLES20.glUniform1fv(cloudP, p.length, p, 0);
        GLES20.glUniform1f(cloudLight, light);
        GLES20.glUniform1i(cloudPuffs, 2);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, cloudQuads[0]);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, cloudQuads[1]);
        for (int i = 0; i < 3; i++) {
            GLES20.glEnableVertexAttribArray(i);
            GLES20.glVertexAttribPointer(i, 4, GLES20.GL_FLOAT, false, 48, i * 16);
        }
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        // The farthest cloud is the one the ship most recently passed, which has come round again.
        // The list runs from the far end of the loop to the start, so that's partway down it.
        int count = cloudAhead.length, passed = 0;
        while (passed < count && cloudAhead[passed] >= p[0]) passed++;
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, (count - passed) * 6, GLES20.GL_UNSIGNED_SHORT, passed * 12);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, passed * 6, GLES20.GL_UNSIGNED_SHORT, 0);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisableVertexAttribArray(2);
        usual();
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, width, height);
    }

    /** Over the far sky already drawn: the fixed stars, then the clouds, then the stars going past. */
    private void sky() {
        stars(starQuads, 0, FIXED, 1, 1, 1);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glUseProgram(blend);
        GLES20.glUniform1i(blendClouds, 3);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisable(GLES20.GL_BLEND);
        stars(starQuads, FIXED, FLY, 1, 1, 1);
    }

    /** Stars, or anything else that's a point of light at some depth, tinted by r, g and b. */
    private void stars(int[] quads, int from, int count, float r, float g, float b) {
        if (star == 0) {
            star = build(STAR_VERTEX, STAR_FRAGMENT, "Star", "star", "corner");
            starP = GLES20.glGetUniformLocation(star, "p");
            starLight = GLES20.glGetUniformLocation(star, "light");
            starWash = GLES20.glGetUniformLocation(star, "wash");
        }
        if (star < 0) return;
        GLES20.glUseProgram(star);
        GLES20.glUniform1fv(starP, p.length, p, 0);
        GLES20.glUniform1f(starLight, light);
        GLES20.glUniform3f(starWash, r, g, b);
        dots(quads, from, count);
    }

    /** Adds the light of some of the squares in a buffer from quads() to the screen. */
    private void dots(int[] quads, int from, int count) {
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quads[0]);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, quads[1]);
        GLES20.glEnableVertexAttribArray(1);
        GLES20.glVertexAttribPointer(0, 4, GLES20.GL_FLOAT, false, 24, 0);
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 24, 16);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, count * 6, GLES20.GL_UNSIGNED_SHORT, from * 12);
        GLES20.glDisable(GLES20.GL_BLEND);
        usual();
    }

    /** Back to the one square covering the screen, which is what everything else draws. */
    private void usual() {
        GLES20.glDisableVertexAttribArray(1);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
    }

    /** A picture() that Caustics or Fireplace draws into every frame, and reads back blurred. */
    private static int blurry(int unit, int wrap) {
        int into = picture(unit, DRAWN, DRAWN);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap);
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        return into;
    }

    /** Makes the smaller, blurrier copies of a picture from blurry() once it's been drawn. */
    private void drawn(int unit) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit);
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, width, height);
    }

    /** Draws the light that falls on the sea bed into its own picture: red, then green, then blue. */
    private void ripples() {
        if (water == 0) {
            water = build(WATER_VERTEX, WATER_FRAGMENT, "Water", "pos");
            waterW = GLES20.glGetUniformLocation(water, "w");
            waterBend = GLES20.glGetUniformLocation(water, "bend");
            waterTint = GLES20.glGetUniformLocation(water, "tint");
            sheet();
            // The picture repeats, so the sea bed can go on forever
            ripplesInto = blurry(4, GLES20.GL_REPEAT);
            if (water > 0 && ripplesInto == 0) water = -1;
            Random random = new Random(11);
            float[] rows = new float[MOTES * 4];
            for (int i = 0; i < MOTES; i++) {
                rows[i * 4] = (random.nextFloat() * 2 - 1) * 5;
                rows[i * 4 + 1] = -0.42f + random.nextFloat() * 3.2f; // from just off the sea bed up
                rows[i * 4 + 2] = random.nextFloat();
                rows[i * 4 + 3] = random.nextFloat();
            }
            moteQuads = quads(rows, 4);
        }
        if (water < 0) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            return;
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ripplesInto);
        GLES20.glViewport(0, 0, DRAWN, DRAWN);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(water);
        GLES20.glUniform1fv(waterW, waves.length, waves, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, sheet[0]);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, sheet[1]);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
        for (int i = 0; i < 3; i++) {
            GLES20.glColorMask(i == 0, i == 1, i == 2, false);
            GLES20.glUniform1f(waterBend, BEND * (1 + SPREAD * (i - 1)));
            GLES20.glUniform3f(waterTint, i == 0 ? 0.16f : 0, i == 1 ? 0.16f : 0, i == 2 ? 0.16f : 0);
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, SHEET_W * SHEET_H * 6, GLES20.GL_UNSIGNED_SHORT, 0);
        }
        // Back to how everything else expects things
        GLES20.glColorMask(true, true, true, true);
        GLES20.glDisable(GLES20.GL_BLEND);
        usual();
        drawn(4);
    }

    /** Draws the flames into their own picture. */
    private void flames() {
        if (fire == 0) {
            fire = build(VERTEX, SHARED + FLAME_FRAGMENT, "Flames", "pos");
            spark = build(SPARK_VERTEX, STAR_FRAGMENT, "Spark", "spark", "corner");
            fireP = GLES20.glGetUniformLocation(fire, "p");
            fireNoise = GLES20.glGetUniformLocation(fire, "noise");
            sparkP = GLES20.glGetUniformLocation(spark, "p");
            sparkLight = GLES20.glGetUniformLocation(spark, "light");
            flamesInto = blurry(5, GLES20.GL_CLAMP_TO_EDGE);
            if (fire > 0 && (spark < 0 || flamesInto == 0)) fire = -1;
            Random random = new Random(5);
            float[] rows = new float[SPARKS * 4];
            for (int i = 0; i < SPARKS; i++) {
                rows[i * 4] = bell(random) * 0.22f; // most start near the middle of the fire
                float high = random.nextFloat();
                rows[i * 4 + 1] = 0.45f + 1.25f * high * high; // and few get far
                rows[i * 4 + 2] = random.nextFloat();
                rows[i * 4 + 3] = random.nextFloat();
            }
            sparkQuads = quads(rows, 4);
        }
        if (fire < 0) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            return;
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, flamesInto);
        GLES20.glViewport(0, 0, DRAWN, DRAWN);
        GLES20.glUseProgram(fire);
        GLES20.glUniform1fv(fireP, p.length, p, 0);
        GLES20.glUniform1i(fireNoise, 1);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        drawn(5);
    }

    /** The sheet of light, as a grid of squares each cut into two triangles. */
    private void sheet() {
        int across = SHEET_W + 1, down = SHEET_H + 1;
        FloatBuffer corners = ByteBuffer.allocateDirect(across * down * 8)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int j = 0; j < down; j++) {
            for (int i = 0; i < across; i++) {
                corners.put(-SHEET_OVER + (1 + 2 * SHEET_OVER) * i / SHEET_W);
                corners.put(-SHEET_OVER + (1 + 2 * SHEET_OVER) * j / SHEET_H);
            }
        }
        ShortBuffer order = ByteBuffer.allocateDirect(SHEET_W * SHEET_H * 12)
                .order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int j = 0; j < SHEET_H; j++) {
            for (int i = 0; i < SHEET_W; i++) {
                int a = j * across + i, b = a + across;
                order.put((short) a).put((short) (a + 1)).put((short) b);
                order.put((short) (a + 1)).put((short) (b + 1)).put((short) b);
            }
        }
        corners.position(0);
        order.position(0);
        GLES20.glGenBuffers(2, sheet, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, sheet[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, across * down * 8, corners, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, sheet[1]);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, SHEET_W * SHEET_H * 12, order, GLES20.GL_STATIC_DRAW);
    }

    /**
     * Each wave travels along its ribbon at its own speed, some one way and some the other, so
     * the shape keeps changing. The long waves take about a minute to pass.
     */
    private void ribbons(double t) {
        p[0] = turn(0.5, 0.10, t);
        p[1] = turn(1.0, 0.23, t);
        p[2] = turn(3.3, -0.08, t);
        p[3] = turn(0, 0.19, t);
        p[4] = turn(0.35, 0.06, t);
        p[5] = turn(1.9, -0.045, t);
        p[6] = 0.21f + 0.03f * (float) Math.sin(turn(0, 0.031, t));
        p[7] = 0.70f + 0.03f * (float) Math.sin(turn(2, 0.043, t));
    }

    private void glow(double t) {
        pool(0, 0.45, 0.30, 0.35, 0.18, 0.050, 0.071, 0.0, 1.0, t);
        pool(1, 1.30, 0.72, 0.38, 0.20, 0.043, 0.060, 2.1, 0.3, t);
        pool(2, 0.90, 0.50, 0.55, 0.28, 0.031, 0.047, 4.0, 2.2, t);
        pool(3, 1.15, 0.25, 0.45, 0.20, 0.057, 0.039, 1.2, 5.0, t);
        pool(4, 0.40, 0.80, 0.30, 0.15, 0.036, 0.064, 3.3, 4.1, t);
        p[10] = turn(0, 0.07, t);
        p[11] = turn(0, -0.05, t);
        p[12] = turn(0, -0.06, t);
        p[13] = turn(0, 0.04, t);
    }

    /** One pool circles its home, at different speeds across and down so the path doesn't repeat. */
    private void pool(int i, double x, double y, double reachX, double reachY,
            double rateX, double rateY, double startX, double startY, double t) {
        p[i * 2] = (float) (x + reachX * Math.sin(t * rateX + startX));
        p[i * 2 + 1] = (float) (y + reachY * Math.cos(t * rateY + startY));
    }

    private void contours(double t) {
        p[0] = turn(0, 0.050, t);
        p[1] = turn(1.7, -0.037, t);
        p[2] = turn(4.1, 0.043, t);
        p[3] = turn(2.6, -0.021, t);
        p[4] = 0.5f / H; // the same width on screen however big the surface is
    }

    /** Plays the game, a generation at a time, and slides the board along slowly. */
    private void life(double t) {
        if (life == 0) life = board();
        double g = t * LIFE_PACE;
        long at = (long) Math.floor(g);
        // One step, however long it's been: nobody saw the ones that were missed
        if (at != generationAt) {
            generationAt = at;
            evolve(true);
        }
        // The change from one generation to the next is over three quarters of the way to the one after
        double part = Math.min(1, (g - at) / 0.75);
        p[0] = (float) (part * part * (3 - 2 * part));
        p[1] = (float) (t * 0.22 % BOARD);
        p[2] = (float) (t * 0.09 % BOARD);
        p[3] = BOARD / (float) width;
    }

    /** A new board, scattered at random and then left to settle for a while. It's different every time. */
    private int board() {
        for (int k = 0; k < 4; k++) {
            int[] tex = new int[1];
            GLES20.glGenTextures(1, tex, 0);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE6 + k);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]);
            // The cells themselves have hard edges, and their glow is smooth
            int filter = k < 2 ? GLES20.GL_NEAREST : GLES20.GL_LINEAR;
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, BOARD, BOARD, 0, GLES20.GL_RGBA,
                    GLES20.GL_UNSIGNED_BYTE, null);
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        Arrays.fill(cells, (byte) 0);
        Arrays.fill(left, 0);
        for (int i = 0; i < lasts.length; i++) lasts[i] = 90 + chance.nextInt(110);
        for (int k = 0; k < 16; k++) scatter(cells, chance.nextInt(BOARD), chance.nextInt(BOARD), 9, 0.36f);
        generation = 0;
        for (int k = 0; k < 60; k++) evolve(k >= 58);
        return 1;
    }

    /** Fills some of a square patch of the board. */
    private void scatter(byte[] into, int x, int y, int size, float share) {
        for (int b = 0; b < size; b++) {
            for (int a = 0; a < size; a++) {
                if (chance.nextFloat() < share) into[(y + b) % BOARD * BOARD + (x + a) % BOARD] = 1;
            }
        }
    }

    /**
     * The next generation. The rules are Conway's, with two changes that keep it going for good: a
     * cell that has lasted long enough burns out, and something new is dropped in now and then.
     * show is whether this generation will be seen, which the ones a new board starts with aren't.
     */
    private void evolve(boolean show) {
        int n = BOARD, wrap = BOARD - 1, alive = 0;
        for (int y = 0; y < n; y++) {
            int up = (y + wrap & wrap) * n, row = y * n, down = (y + 1 & wrap) * n;
            for (int x = 0; x < n; x++) {
                int l = x + wrap & wrap, r = x + 1 & wrap, i = row + x;
                int around = cells[up + l] + cells[up + x] + cells[up + r] + cells[row + l] + cells[row + r]
                        + cells[down + l] + cells[down + x] + cells[down + r];
                boolean on = around == 3 || around == 2 && cells[i] == 1;
                if (on && cells[i] == 1 && age[i] >= lasts[i]) on = false;
                next[i] = (byte) (on ? 1 : 0);
                if (on) alive++;
            }
        }
        // More often when there isn't much left
        generation++;
        if (generation % (alive < n * n * 0.05 ? 3 : 12) == 0) {
            int x = chance.nextInt(n), y = chance.nextInt(n);
            if (chance.nextFloat() < 0.35f) scatter(next, x, y, 5 + chance.nextInt(5), 0.42f);
            else {
                boolean flipX = chance.nextBoolean(), flipY = chance.nextBoolean(), turn = chance.nextBoolean();
                for (int[] at : SHAPES[chance.nextInt(SHAPES.length)]) {
                    int a = turn ? at[1] : at[0], b = turn ? at[0] : at[1];
                    next[(y + (flipY ? -b : b) & wrap) * n + (x + (flipX ? -a : a) & wrap)] = 1;
                }
            }
        }
        for (int i = 0; i < n * n; i++) {
            if (next[i] == 1) {
                age[i] = cells[i] == 1 ? age[i] + 1 : 0;
                left[i] = 0;
            } else left[i] = cells[i] == 1 ? 1 : left[i] * 0.72f;
            if (!show) continue;
            neon[0] = neon[1] = neon[2] = 0;
            if (next[i] == 1) {
                System.arraycopy(NEON[0], 0, neon, 0, 3);
                for (int k = 0; k < NEON_AT.length; k++) {
                    float by = smooth((age[i] - NEON_AT[k][0]) / (NEON_AT[k][1] - NEON_AT[k][0]));
                    for (int c = 0; c < 3; c++) neon[c] += (NEON[k + 1][c] - neon[c]) * by;
                }
            }
            for (int c = 0; c < 3; c++) cellBytes.put(i * 4 + c, (byte) (neon[c] * 255));
            cellBytes.put(i * 4 + 3, (byte) (left[i] * 255));
            // What it adds to the glow: its own light, or a little violet where one has just died
            lit[i * 3] = neon[0] + 0.20f * left[i];
            lit[i * 3 + 1] = neon[1] + 0.05f * left[i];
            lit[i * 3 + 2] = neon[2] + 0.42f * left[i];
        }
        byte[] swap = cells;
        cells = next;
        next = swap;
        if (!show) return;
        // The glow is every cell's light spread over the cells around it
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                for (int c = 0; c < 3; c++) {
                    float sum = 0;
                    for (int b = -1; b <= 1; b++) {
                        for (int a = -1; a <= 1; a++) {
                            sum += lit[((y + b & wrap) * n + (x + a & wrap)) * 3 + c] * (2 - Math.abs(a)) * (2 - Math.abs(b));
                        }
                    }
                    glowBytes.put((y * n + x) * 4 + c, (byte) Math.min(255, sum / 16 * 255));
                }
            }
        }
        newest = 1 - newest;
        GLES20.glActiveTexture(GLES20.GL_TEXTURE6 + newest);
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, cellBytes);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE8 + newest);
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, glowBytes);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }

    /** Long waves roll slower than short ones, as they do on real water. */
    private void caustics(double t) {
        for (int i = 0; i < WAVES.length; i++) {
            waves[i] = turn(i * 1.9, 0.10 * Math.sqrt(2 * Math.PI * Math.hypot(WAVES[i][0], WAVES[i][1])), t);
        }
        // The sand's pattern repeats every 32, and the light's fits into that a whole number of times
        p[0] = (float) (t * SWIM % 32);
        p[1] = (float) (t * SWIM / 2.5 % 1);
        p[2] = 1;
        p[3] = 0;
        // The swimmer bobs and looks about a little
        p[4] = (float) (0.03 * Math.sin(t * 0.11));
        p[5] = (float) (0.32 + 0.02 * Math.sin(t * 0.17 + 1));
        p[6] = 2f / height;
        p[7] = 0.002f;
        p[8] = turn(0, 1.3, t);
        p[9] = (float) (t * 0.004 % 1);
        p[10] = (float) ((t * 0.0027 + 0.4) % 1);
    }

    /** The noise repeats every GRAIN, so anything that scrolls through it can wrap there. */
    private void fireplace(double t) {
        t *= FIRE_PACE;
        p[0] = (float) (t * 0.36 % GRAIN);
        p[1] = (float) (t * 0.90 % GRAIN);
        p[2] = (float) (t * 2.3 % GRAIN);
        p[4] = (float) (t * 0.03 % GRAIN);
        p[6] = (float) (t * 0.12 % GRAIN);
        p[7] = (float) (t / 6 % 1); // a spark lasts this many seconds
        p[11] = 2f / height;
    }

    /** The ship's heading wanders a little, so everything slowly rolls and swings about. */
    private void galaxy(double t) {
        double roll = -0.21 + 0.05 * Math.sin(t * 0.021);
        p[0] = (float) (t * GALAXY_SPEED / 5.0 % 1);
        p[1] = (float) (t * GALAXY_SPEED / 2.5 % 1);
        p[2] = (float) Math.cos(roll);
        p[3] = (float) Math.sin(roll);
        p[4] = (float) (0.05 + 0.06 * Math.sin(t * 0.013));
        p[5] = (float) (0.20 + 0.04 * Math.sin(t * 0.017 + 1));
        p[6] = 2f / height;
        p[7] = 0.013f;
        p[8] = turn(0, 1.3, t);
    }

    /** An angle that advances at a steady rate. */
    private static float turn(double start, double perSecond, double t) {
        return (float) ((start + perSecond * t) % (2 * Math.PI));
    }

    private static float smooth(float x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    private static int build(String vertex, String fragment, String name, String... attributes) {
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, vertex));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, fragment));
        for (int i = 0; i < attributes.length; i++) GLES20.glBindAttribLocation(program, i, attributes[i]);
        GLES20.glLinkProgram(program);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] != 0) return program;
        Log.e("Backdrop", name + " link failed: " + GLES20.glGetProgramInfoLog(program));
        return -1;
    }

    private static int shader(int type, String source) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, source);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) Log.e("Backdrop", "compile failed: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }
}
