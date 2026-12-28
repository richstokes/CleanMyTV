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
import java.util.Calendar;
import java.util.Random;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * The moving background, drawn by the GPU every frame. There are a few to choose from, and the
 * choice is shared by the home screen and the screensaver. Most take their colors from
 * {@link Sky}. Caustics and Fireplace keep their own, since water is blue and fire isn't.
 *
 * Each one is a fragment shader, apart from the light in Caustics, which is a sheet of triangles
 * bent the way water bends light. Anything that depends on the time is worked out here and handed
 * over in p[], already wrapped to a small range: the TV's uptime is too big a number for the GPU
 * to do smooth arithmetic on.
 */
final class Backdrop extends GLSurfaceView implements GLSurfaceView.Renderer {
    static final String[] NAMES = {"Ribbons", "Glow", "Contours", "Horizon", "Caustics", "Fireplace"};
    private static final int RIBBONS = 0, GLOW = 1, CONTOURS = 2, HORIZON = 3, CAUSTICS = 4, FIREPLACE = 5;
    // Soft ones are drawn at half the UI's size and scaled up. Thin lines need every pixel.
    private static final boolean[] FULL_SIZE = {false, false, true, false, true, false};
    private static final int W = 960, H = 540;
    // The sheet of light in Caustics: this many squares, reaching a little past the screen's edges
    private static final int SHEET_W = 300, SHEET_H = 170;
    private static final float SHEET_OVER = 0.12f;
    // How far the water bends the light. Red bends a little less than green, and blue a little more.
    private static final float BEND = 0.82f, SPREAD = 0.015f;
    // The waves in Caustics, as in its vertex shader: how many fit across the screen each way
    private static final double[][] WAVES = {{5.1, 2.2}, {-3.4, 6.3}, {8.6, -4.9}, {-9.8, -7.4},
            {2.9, 13.6}, {15.2, 6.1}, {-12.7, 14.9}, {19.5, -11.8}, {-22.3, -3.6}, {7.4, -24.1}};
    private static final int GRAIN = 64;
    // Everything in the fire runs at this fraction of the speed it was first tuned at, which was too lively
    private static final double FIRE_PACE = 0.72;
    private static final float ASPECT = 16 / 9f;
    private static final float HORIZON_AT = 0.47f;
    // The hills repeat this often, so their drift can wrap around
    private static final double HILL_REPEAT = 2 * Math.PI / 1.7;

    static int saved(Context c) {
        int style = c.getSharedPreferences("backdrop", Context.MODE_PRIVATE).getInt("style", RIBBONS);
        return style >= 0 && style < NAMES.length ? style : RIBBONS;
    }

    static void save(Context c, int style) {
        c.getSharedPreferences("backdrop", Context.MODE_PRIVATE).edit().putInt("style", style).apply();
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

            // Horizon: hills drifting past under a sun or moon that follows the clock.
            // p: 0-3 how far each layer of hills has drifted, 4-5 where the sun or moon is, 6 whether
            // it's the moon, 7 how much it's night, 8-9 the stars' twinkling
            ""
            + "float hash(vec2 c) { return fract(sin(dot(c, vec2(12.9898, 78.233))) * 43758.5453); }\n"
            + "float ridge(float x) {\n"
            + "  return 0.6 * sin(x * 1.7) + 0.3 * sin(x * 3.4 + 1.3) + 0.1 * sin(x * 8.5 + 4.0);\n"
            + "}\n"
            + "void main() {\n"
            + "  float x = uv.x * ASPECT, y = uv.y;\n"
            + "  const float H = 0.47;\n"
            // Sky: dark overhead, glowing toward the horizon
            + "  float low = smoothstep(-0.1, H + 0.05, y);\n"
            + "  vec3 s = base + one * 0.06 + (one * 0.50 + two * 0.22) * low * low * low;\n"
            // Stars, each in its own cell and twinkling out of step with the rest
            + "  vec2 cell = floor(vec2(x, y) * 34.0), inCell = fract(vec2(x, y) * 34.0);\n"
            + "  float r = hash(cell);\n"
            + "  vec2 at = vec2(hash(cell + 7.0), hash(cell + 13.0)) * 0.7 + 0.15;\n"
            + "  float star = step(0.86, r) * smoothstep(0.11, 0.0, length(inCell - at));\n"
            + "  star *= 0.55 + 0.45 * sin(p[8] + r * 40.0) * sin(p[9] + r * 23.0);\n"
            + "  s += vec3(0.75, 0.82, 1.0) * star * p[7] * (1.0 - low) * 0.9;\n"
            // The sun, or a smaller and paler moon
            + "  float d = length(vec2(x, y) - vec2(p[4], p[5]));\n"
            + "  vec3 lit = mix(edge, vec3(0.85, 0.90, 1.0), p[6] * 0.7);\n"
            + "  float size = mix(0.050, 0.032, p[6]);\n"
            + "  s += lit * (mix(0.50, 0.22, p[6]) * exp(-d * d / 0.05) + 0.25 * exp(-d * d / 0.4));\n"
            + "  s += lit * 1.4 * (1.0 - smoothstep(size - 0.003, size + 0.003, d));\n"
            // Hills, far to near. Far ones are hazy and slow, near ones dark and quicker.
            + "  vec3 haze = base + one * 0.40 + two * 0.18;\n"
            + "  for (int i = 0; i < 4; i++) {\n"
            + "    float f = float(i);\n"
            + "    float top = H + 0.02 + 0.075 * f - (0.045 + 0.012 * f) * ridge(x * (1.6 - 0.25 * f) + p[i]);\n"
            + "    float below = y - top;\n"
            + "    vec3 hill = mix(haze * 0.62, base * 1.4, f / 3.0);\n"
            + "    hill += one * 0.16 * exp(-max(below, 0.0) / 0.045) * (1.0 - f / 4.0);\n" // mist along each ridge
            + "    s = mix(s, hill, smoothstep(0.0, 0.004, below));\n"
            + "  }\n"
            + "  gl_FragColor = finish(s);\n"
            + "}\n",

            // Caustics: only the water itself. The light is drawn over it, see WATER_VERTEX.
            ""
            + "void main() {\n"
            // Deep blue, lighter toward the top where the light comes in
            + "  float up = 1.0 - uv.y;\n"
            + "  gl_FragColor = finish(vec3(0.002, 0.020, 0.045) + vec3(0.0, 0.035, 0.06) * up * up);\n"
            + "}\n",

            // Fireplace: flames along the bottom, with embers under them and sparks above.
            // p: 0-2 how far the coarse, medium and fine turbulence has risen, 4 its sideways drift,
            // 6 a slow clock for the embers and the fire's height, 7-9 the sparks, 10 the flicker
            ""
            + "float n(vec2 c) {\n"
            + "  vec2 f = fract(c);\n"
            + "  return texture2D(noise, (floor(c) + f * f * (3.0 - 2.0 * f) + 0.5) / 64.0).r;\n"
            + "}\n"
            // Noise with finer noise layered on top, like the billows in smoke
            + "float billow(vec2 c) {\n"
            + "  return 0.5 * n(c) + 0.25 * n(c * 2.0 + 7.0) + 0.125 * n(c * 4.0 + 19.0) + 0.0625 * n(c * 8.0 + 3.0);\n"
            + "}\n"
            + "float spark(float x, float y, float columns, float phase) {\n"
            + "  float col = floor(x * columns);\n"
            + "  float r = texture2D(grain, vec2((col + 0.5) / 64.0, 0.008)).r;\n"
            + "  float r2 = texture2D(grain, vec2((col + 0.5) / 64.0, 0.4)).r;\n"
            + "  float life = fract(phase + r);\n"
            + "  vec2 at = vec2((col + 0.5 + 0.35 * sin(life * 9.0 + r * 30.0)) / columns, 0.10 + life * (0.5 + 0.6 * r2));\n"
            + "  vec2 d = (vec2(x, y) - at) * vec2(1.0, 0.45);\n"
            + "  return step(0.45, r2) * (1.0 - life) * (1.0 - life) * exp(-dot(d, d) / 0.0000035);\n"
            + "}\n"
            + "void main() {\n"
            + "  float x = uv.x * ASPECT, y = 1.0 - uv.y;\n"
            // Rising air pushes the flames about, more so the higher up they are
            + "  vec2 push = vec2(billow(vec2(x * 1.8 + p[4], y * 1.3 - p[0])),\n"
            + "      billow(vec2(x * 1.8 + 31.0 - p[4], y * 1.3 - p[0] + 17.0))) - 0.47;\n"
            + "  vec2 at = vec2(x + push.x * (0.05 + 0.55 * y), y + push.y * 0.22 * y);\n"
            // How high the fire reaches here. It's taller in some places, and that shifts about slowly.
            + "  float tall = 0.13 + 0.62 * n(vec2(x * 1.1, p[6])) * n(vec2(x * 2.7 + 9.0, p[6] * 1.7 + 4.0));\n"
            // Turbulence streaming upward, stretched tall, with thin licks riding on it
            + "  float body = billow(vec2(at.x * 5.0, at.y * 1.7 - p[1]));\n"
            + "  float lick = 1.0 - abs(2.0 * n(vec2(at.x * 14.0, at.y * 2.6 - p[2])) - 1.0);\n"
            + "  float reach = body * 1.5 + lick * lick * 0.75;\n"
            // Inside the flame up to where the turbulence lets it reach, fading out fast past that
            + "  float f = clamp(1.0 - 1.9 * max(0.0, at.y / tall - reach + 0.3), 0.0, 1.0);\n"
            + "  float fine = billow(vec2(at.x * 13.0 + 5.0, at.y * 5.0 - p[2] * 1.3));\n"
            + "  float heat = f * f * (0.10 + 0.85 * body + 0.75 * fine * lick) * (1.0 - 0.3 * clamp(at.y / tall, 0.0, 1.0));\n"
            // Deep red at the edges, through orange, to pale yellow where it's hottest
            + "  float h3 = heat * heat * heat;\n"
            + "  vec3 flame = vec3(1.45 * heat, 1.15 * h3, 0.55 * h3 * h3);\n"
            + "  vec3 s = vec3(0.016, 0.006, 0.004);\n"
            // The room lit by the fire, flickering a little
            + "  s += vec3(0.30, 0.075, 0.018) * exp(-y * 2.9) * p[10];\n"
            + "  s += flame;\n"
            // Embers along the bottom, each pulsing at its own pace
            + "  float ember = n(vec2(x * 21.0, y * 34.0)) * n(vec2(x * 7.0 + 5.0, p[6] * 3.0));\n"
            + "  s += vec3(1.5, 0.34, 0.04) * ember * ember * 5.0 * smoothstep(0.06, 0.0, y);\n"
            // Sparks drifting up
            + "  float sp = spark(x, y, 9.0, p[7]) + spark(x + 0.37, y, 13.0, p[8]) + spark(x + 0.81, y, 17.0, p[9]);\n"
            + "  s += vec3(1.7, 0.8, 0.25) * sp;\n"
            + "  gl_FragColor = finish(s);\n"
            + "}\n",
    };

    // Light on the floor of a pool. A flat sheet of light goes through the water's surface, and
    // each corner of each triangle lands wherever the waves above it send it.
    // p: 0-9 how far along each wave is
    private static final String WATER_VERTEX = ""
            + "attribute vec2 pos;\n"
            + "uniform float p[16];\n"
            + "uniform float bend;\n"
            + "varying float bright;\n"
            + "const float ASPECT = 1.7778;\n"
            // One wave on the surface: adds its slope to g and its curvature to c (xx, yy, xy)
            + "void wave(vec2 q, vec2 k, float amp, float phase, inout vec2 g, inout vec3 c) {\n"
            + "  float a = dot(q, k) + phase;\n"
            + "  g += amp * cos(a) * k;\n"
            + "  float s = -amp * sin(a);\n"
            + "  c += s * vec3(k.x * k.x, k.y * k.y, k.x * k.y);\n"
            + "}\n"
            + "void main() {\n"
            // The sheet of light before it meets the water. It's a little bigger than the screen.
            + "  vec2 q = vec2(pos.x * ASPECT, pos.y);\n"
            + "  vec2 g = vec2(0.0);\n"
            + "  vec3 c = vec3(0.0);\n"
            + "  wave(q, vec2(5.1, 2.2), 0.0100, p[0], g, c);\n"
            + "  wave(q, vec2(-3.4, 6.3), 0.0085, p[1], g, c);\n"
            + "  wave(q, vec2(8.6, -4.9), 0.0052, p[2], g, c);\n"
            + "  wave(q, vec2(-9.8, -7.4), 0.0040, p[3], g, c);\n"
            + "  wave(q, vec2(2.9, 13.6), 0.0032, p[4], g, c);\n"
            + "  wave(q, vec2(15.2, 6.1), 0.0026, p[5], g, c);\n"
            + "  wave(q, vec2(-12.7, 14.9), 0.0019, p[6], g, c);\n"
            + "  wave(q, vec2(19.5, -11.8), 0.0015, p[7], g, c);\n"
            + "  wave(q, vec2(-22.3, -3.6), 0.0013, p[8], g, c);\n"
            + "  wave(q, vec2(7.4, -24.1), 0.0011, p[9], g, c);\n"
            // Each ray is bent by the slope of the water where it goes in
            + "  vec2 landed = q + bend * g;\n"
            // Where the rays crowd together the floor is brighter, by exactly how much they were squeezed
            + "  float squeeze = (1.0 + bend * c.x) * (1.0 + bend * c.y) - bend * bend * c.z * c.z;\n"
            + "  bright = 1.0 / max(abs(squeeze), 0.07);\n"
            + "  gl_Position = vec4(landed.x / ASPECT * 2.0 - 1.0, 1.0 - landed.y * 2.0, 0.0, 1.0);\n"
            + "}\n";

    private static final String WATER_FRAGMENT = ""
            + "precision mediump float;\n"
            + "uniform vec3 tint;\n"
            + "varying float bright;\n"
            + "void main() {\n"
            + "  gl_FragColor = vec4(tint * bright, 1.0);\n"
            + "}\n";

    private final float light;
    private final FloatBuffer quad;
    private static final String[] UNIFORMS = {"base", "one", "two", "edge", "light", "grainScale", "p", "noise"};
    private final int[] programs = new int[NAMES.length]; // 0 until built, -1 if it wouldn't build
    private final int[][] at = new int[NAMES.length][UNIFORMS.length];
    private int water; // the program for the light in Caustics. 0 until built, -1 if it wouldn't build
    private int waterP, waterBend, waterTint;
    private final int[] sheet = new int[2];
    private final float[] p = new float[16];
    private float[] palette;
    private float hour;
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
        water = 0;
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
            programs[style] = build(VERTEX, SHARED + FRAGMENT[style], NAMES[style]);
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
            hour = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f;
            palette = Sky.colors(hour);
        }
        double t = now / 1000.0;
        switch (style) {
            case GLOW: glow(t); break;
            case CONTOURS: contours(t); break;
            case HORIZON: horizon(t); break;
            case CAUSTICS: caustics(t); break;
            case FIREPLACE: fireplace(t); break;
            default: ribbons(t);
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
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        if (style == CAUSTICS) water();
    }

    /** Adds the light to the water already drawn, once each for red, green and blue. */
    private void water() {
        if (water == 0) {
            water = build(WATER_VERTEX, WATER_FRAGMENT, "Water");
            waterP = GLES20.glGetUniformLocation(water, "p");
            waterBend = GLES20.glGetUniformLocation(water, "bend");
            waterTint = GLES20.glGetUniformLocation(water, "tint");
            sheet();
        }
        if (water < 0) return;
        GLES20.glUseProgram(water);
        GLES20.glUniform1fv(waterP, p.length, p, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, sheet[0]);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, sheet[1]);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
        for (int i = 0; i < 3; i++) {
            GLES20.glColorMask(i == 0, i == 1, i == 2, false);
            GLES20.glUniform1f(waterBend, BEND * (1 + SPREAD * (i - 1)));
            GLES20.glUniform3f(waterTint, i == 0 ? 0.045f * light : 0, i == 1 ? 0.150f * light : 0,
                    i == 2 ? 0.185f * light : 0);
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, SHEET_W * SHEET_H * 6, GLES20.GL_UNSIGNED_SHORT, 0);
        }
        // Back to how the other backgrounds expect things
        GLES20.glColorMask(true, true, true, true);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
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

    private void horizon(double t) {
        for (int i = 0; i < 4; i++) p[i] = (float) ((t * (0.006 + 0.007 * i) + i * 5.3) % HILL_REPEAT);
        // Up on the left at 6, overhead at 12, down on the right at 18. Then the moon does the same.
        boolean day = hour >= 6 && hour < 18;
        double across = day ? (hour - 6) / 12 : ((hour + 6) % 24) / 12;
        p[4] = (float) (ASPECT * (0.10 + 0.80 * across));
        p[5] = (float) (HORIZON_AT + 0.05 - 0.40 * Math.sin(Math.PI * across));
        p[6] = day ? 0 : 1;
        p[7] = 1 - smooth((hour - 5) / 2) + smooth((hour - 17) / 2);
        p[8] = turn(0, 0.9, t);
        p[9] = turn(0, 0.37, t);
    }

    /** Long waves roll slower than short ones, as they do on real water. */
    private void caustics(double t) {
        for (int i = 0; i < WAVES.length; i++) {
            p[i] = turn(i * 1.9, 0.10 * Math.sqrt(Math.hypot(WAVES[i][0], WAVES[i][1])), t);
        }
    }

    /** The noise repeats every GRAIN, so anything that scrolls through it can wrap there. */
    private void fireplace(double t) {
        t *= FIRE_PACE;
        p[0] = (float) (t * 0.36 % GRAIN);
        p[1] = (float) (t * 0.90 % GRAIN);
        p[2] = (float) (t * 2.3 % GRAIN);
        p[4] = (float) (t * 0.03 % GRAIN);
        p[6] = (float) (t * 0.12 % GRAIN);
        p[7] = (float) (t * 0.07 % 1);
        p[8] = (float) (t * 0.10 % 1);
        p[9] = (float) (t * 0.14 % 1);
        p[10] = (float) (0.85 + 0.08 * Math.sin(t * 5.3) + 0.05 * Math.sin(t * 8.9 + 1)
                + 0.04 * Math.sin(t * 2.1 + 2));
    }

    /** An angle that advances at a steady rate. */
    private static float turn(double start, double perSecond, double t) {
        return (float) ((start + perSecond * t) % (2 * Math.PI));
    }

    private static float smooth(float x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    private static int build(String vertex, String fragment, String name) {
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, vertex));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, fragment));
        GLES20.glBindAttribLocation(program, 0, "pos");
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
