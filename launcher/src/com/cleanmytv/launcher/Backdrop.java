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
import java.util.Calendar;
import java.util.Random;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * The moving background, drawn by the GPU every frame. There are a few to choose from, and the
 * choice is shared by the home screen and the screensaver. Colors come from {@link Sky}.
 *
 * Each one is a fragment shader. Anything that depends on the time is worked out here and handed
 * over in p[], already wrapped to a small range: the TV's uptime is too big a number for the GPU
 * to do smooth arithmetic on.
 */
final class Backdrop extends GLSurfaceView implements GLSurfaceView.Renderer {
    static final String[] NAMES = {"Ribbons", "Glow", "Contours", "Horizon"};
    private static final int RIBBONS = 0, GLOW = 1, CONTOURS = 2, HORIZON = 3;
    // Soft ones are drawn at half the UI's size and scaled up. Thin lines need every pixel.
    private static final boolean[] FULL_SIZE = {false, false, true, false};
    private static final int W = 960, H = 540;
    private static final int GRAIN = 64;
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
            + "uniform sampler2D grain;\n"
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
    };

    private final float light;
    private final FloatBuffer quad;
    private static final String[] UNIFORMS = {"base", "one", "two", "edge", "light", "grainScale", "p"};
    private final int[] programs = new int[NAMES.length]; // 0 until built, -1 if it wouldn't build
    private final int[][] at = new int[NAMES.length][UNIFORMS.length];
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
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glEnableVertexAttribArray(0);

        byte[] noise = new byte[GRAIN * GRAIN];
        new Random(1).nextBytes(noise);
        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, GRAIN, GRAIN, 0,
                GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.wrap(noise));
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
            programs[style] = build(style);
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
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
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

    /** An angle that advances at a steady rate. */
    private static float turn(double start, double perSecond, double t) {
        return (float) ((start + perSecond * t) % (2 * Math.PI));
    }

    private static float smooth(float x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    private static int build(int style) {
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, SHARED + FRAGMENT[style]));
        GLES20.glBindAttribLocation(program, 0, "pos");
        GLES20.glLinkProgram(program);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] != 0) return program;
        Log.e("Backdrop", NAMES[style] + " link failed: " + GLES20.glGetProgramInfoLog(program));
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
