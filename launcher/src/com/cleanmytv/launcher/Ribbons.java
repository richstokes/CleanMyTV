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
 * The backdrop: two ribbons of light that ripple and flow, drawn by the GPU every frame.
 * Colors come from {@link Sky}.
 */
final class Ribbons extends GLSurfaceView implements GLSurfaceView.Renderer {
    // Drawn at half the UI's size and scaled up. It's all soft gradients, so nothing is lost.
    private static final int W = 960, H = 540;
    private static final int GRAIN = 64;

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

    private static final String FRAGMENT = ""
            + "#ifdef GL_FRAGMENT_PRECISION_HIGH\n"
            + "precision highp float;\n"
            + "#else\n"
            + "precision mediump float;\n"
            + "#endif\n"
            + "uniform vec3 base, one, two, edge;\n"
            + "uniform float light;\n"
            + "uniform vec4 wave;\n" // phases of the long and short waves in each ribbon
            + "uniform vec4 glow;\n" // phase of each ribbon's bright patches, then how high each one sits
            + "uniform sampler2D grain;\n"
            + "varying vec2 uv;\n"
            + "varying vec2 grainAt;\n"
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
            // Where each ribbon's bright edge runs, and how bright it is along the way
            + "  float a = glow.z + 0.17 * sin(u * 3.4 + wave.x) + 0.05 * sin(u * 8.3 + wave.y);\n"
            + "  float b = glow.w + 0.17 * sin(u * 2.9 + wave.z) + 0.05 * sin(u * 7.1 + wave.w);\n"
            + "  float ga = sin(u * 2.3 + glow.x);\n"
            + "  float gb = sin(u * 2.6 + glow.y);\n"
            + "  ga = 0.35 + 0.65 * ga * ga;\n"
            + "  gb = 0.30 + 0.70 * gb * gb;\n"
            + "  float r1 = ribbon(v - a, 0.30) * ga;\n"
            + "  float r2 = ribbon(v - b, 0.34) * gb;\n"
            + "  float e = (line(v - a) * ga + 0.8 * line(v - b) * gb) * 0.55;\n"
            // Keep the top right dark, behind the buttons
            + "  float shade = 1.0 - 0.55 * smoothstep(0.45, 0.85, u) * smoothstep(0.0, 1.0, (0.32 - v) / 0.25);\n"
            + "  vec3 s = base + (one * r1 + two * r2 + edge * e) * shade;\n"
            // Roll off highlights instead of clipping them
            + "  vec3 c = light * (1.0 - exp(-s * 1.2143));\n"
            // A little noise hides banding in the dark areas
            + "  float n = texture2D(grain, grainAt).r - 0.5;\n"
            + "  gl_FragColor = vec4(c + n / 255.0, 1.0);\n"
            + "}\n";

    private final float light;
    private final FloatBuffer quad;
    private int program;
    private int uBase, uOne, uTwo, uEdge, uWave, uGlow;
    private long paletteAt;

    /** light is 0 to 1: full strength for the home screen, dim for the screensaver. */
    Ribbons(Context c, float light) {
        super(c);
        this.light = light;
        quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 0, 0, 0);
        getHolder().setFormat(PixelFormat.RGBX_8888);
        getHolder().setFixedSize(W, H);
        setRenderer(this);
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT));
        GLES20.glBindAttribLocation(program, 0, "pos");
        GLES20.glLinkProgram(program);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            // Leaves the backdrop black, which is still a usable home screen
            Log.e("Ribbons", "link failed: " + GLES20.glGetProgramInfoLog(program));
            program = 0;
            return;
        }
        GLES20.glUseProgram(program);
        uBase = GLES20.glGetUniformLocation(program, "base");
        uOne = GLES20.glGetUniformLocation(program, "one");
        uTwo = GLES20.glGetUniformLocation(program, "two");
        uEdge = GLES20.glGetUniformLocation(program, "edge");
        uWave = GLES20.glGetUniformLocation(program, "wave");
        uGlow = GLES20.glGetUniformLocation(program, "glow");
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "light"), light);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "grainScale"),
                W / (float) GRAIN, H / (float) GRAIN);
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
        paletteAt = 0;
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int w, int h) {
        GLES20.glViewport(0, 0, w, h);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        if (program == 0) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            return;
        }
        // Follows the TV's uptime, so the ribbons don't jump when you come back to them
        long now = SystemClock.elapsedRealtime();
        if (paletteAt == 0 || now - paletteAt > 60000) {
            paletteAt = now;
            Calendar c = Calendar.getInstance();
            float[] p = Sky.colors(c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f);
            GLES20.glUniform3f(uBase, p[0], p[1], p[2]);
            GLES20.glUniform3f(uOne, p[3], p[4], p[5]);
            GLES20.glUniform3f(uTwo, p[6], p[7], p[8]);
            GLES20.glUniform3f(uEdge, p[9], p[10], p[11]);
        }
        double t = now / 1000.0;
        // Each wave travels along its ribbon at its own speed, some one way and some the other,
        // so the shape keeps changing. The long waves take about a minute to pass.
        GLES20.glUniform4f(uWave, turn(0.5, 0.10, t), turn(1.0, 0.23, t),
                turn(3.3, -0.08, t), turn(0, 0.19, t));
        GLES20.glUniform4f(uGlow, turn(0.35, 0.06, t), turn(1.9, -0.045, t),
                0.21f + 0.03f * (float) Math.sin(turn(0, 0.031, t)),
                0.70f + 0.03f * (float) Math.sin(turn(2, 0.043, t)));
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** An angle that advances at a steady rate, kept small so the GPU doesn't lose precision. */
    private static float turn(double start, double perSecond, double t) {
        return (float) ((start + perSecond * t) % (2 * Math.PI));
    }

    private static int shader(int type, String source) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, source);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) Log.e("Ribbons", "compile failed: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }
}
