package com.ironjarvis.deck;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

/**
 * MCU particle-constellation orb (Mark VII / Mark LV live theming).
 * Pure Canvas 2D Fibonacci-sphere points, depth shading, constellation links,
 * orbital rings, degree dial, corner-bracket frame and audio-reactive waveform.
 * Adaptive frame rate (30 fps idle, 45 fps active), hardware layer, zero assets.
 */
public class McuHudView extends View {
    private static final int POINT_COUNT = 560;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[][] pts = new float[POINT_COUNT][4]; // x,y,z,phase
    private final int[][] links = new int[64][2];
    private int linkCount = 0;
    private float rippleT = -10f;

    private String theme = "mk7";
    private String mode = "idle";
    private int accent = Color.rgb(92, 214, 255);
    private int rim = Color.rgb(142, 108, 255);
    private int coreCol = Color.rgb(220, 248, 255);
    private int powerPct = -1;
    private float level = 0f;
    private float smooth = 0f;
    private boolean muted = false;
    private boolean frozen = false;
    private float measuredFps = 0f;
    private float yaw = 0f;
    private final long bootMs = System.currentTimeMillis();
    private long lastFrameMs = 0L;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (frozen || !isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
            long now = System.currentTimeMillis();
            long interval = active() ? 22L : 33L;
            if (now - lastFrameMs >= interval) {
                long delta = now - lastFrameMs;
                if (delta > 0) {
                    float inst = 1000f / delta;
                    measuredFps = measuredFps <= 0f ? inst : measuredFps * 0.85f + inst * 0.15f;
                }
                lastFrameMs = now;
                yaw += active() ? 0.022f : 0.010f;
                smooth = smooth * 0.74f + level * 0.26f;
                invalidate();
            }
            postDelayed(this, interval);
        }
    };

    public McuHudView(Context context) { super(context); init(); }
    public McuHudView(Context context, AttributeSet attrs) { super(context, attrs); init(); }

    private void init() {
        stroke.setStyle(Paint.Style.STROKE);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        dot.setStyle(Paint.Style.FILL);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);
        text.setTextAlign(Paint.Align.CENTER);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        buildSphere();
        resolvePalette();
    }

    private void buildSphere() {
        double golden = Math.PI * (3.0 - Math.sqrt(5.0));
        for (int i = 0; i < POINT_COUNT; i++) {
            float y = 1f - (i / (float) (POINT_COUNT - 1)) * 2f;
            float r = (float) Math.sqrt(Math.max(0.0, 1.0 - y * y));
            double th = golden * i;
            float jitter = 0.86f + ((i * 37) % 100) / 100f * 0.18f;
            pts[i][0] = (float) Math.cos(th) * r * jitter;
            pts[i][1] = y * jitter;
            pts[i][2] = (float) Math.sin(th) * r * jitter;
            pts[i][3] = (float) ((i % 23) / 23.0 * Math.PI * 2.0);
        }
        for (int i = 0; i < POINT_COUNT && linkCount < links.length; i += 13) {
            int best = -1;
            float bestD = 0.72f;
            for (int j = i + 13; j < POINT_COUNT; j += 13) {
                float d = dist(pts[i], pts[j]);
                if (d > 0.28f && d < bestD) { bestD = d; best = j; }
            }
            if (best >= 0) {
                links[linkCount][0] = i;
                links[linkCount][1] = best;
                linkCount++;
            }
        }
    }

    private static float dist(float[] a, float[] b) {
        float dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public void setTheme(String next) {
        String t = next == null ? "mk7" : next.toLowerCase(Locale.US);
        if (!java.util.Arrays.asList("mk7", "mklv", "crimson", "emerald", "arctic", "violet").contains(t)) {
            t = "mk7";
        }
        if (t.equals(theme)) return;
        theme = t;
        resolvePalette();
        invalidate();
    }

    public void setState(String next) {
        String m = next == null ? "idle" : next.toLowerCase(Locale.US);
        if (m.equals(mode)) return;
        mode = m;
        rippleT = (System.currentTimeMillis() - bootMs) / 1000f;
        resolvePalette();
        invalidate();
    }

    private void resolvePalette() {
        int pri, violet, white;
        switch (theme) {
            case "mklv": pri = Color.rgb(255, 195, 77); violet = Color.rgb(63, 216, 255); white = Color.rgb(255, 244, 210); break;
            case "crimson": pri = Color.rgb(255, 92, 112); violet = Color.rgb(255, 185, 77); white = Color.rgb(255, 224, 224); break;
            case "emerald": pri = Color.rgb(72, 236, 168); violet = Color.rgb(63, 216, 255); white = Color.rgb(220, 255, 240); break;
            case "arctic": pri = Color.rgb(190, 232, 255); violet = Color.rgb(92, 150, 255); white = Color.rgb(250, 253, 255); break;
            case "violet": pri = Color.rgb(186, 132, 255); violet = Color.rgb(92, 214, 255); white = Color.rgb(242, 230, 255); break;
            default: pri = Color.rgb(92, 214, 255); violet = Color.rgb(142, 108, 255); white = Color.rgb(220, 248, 255); break;
        }
        switch (mode) {
            case "listening":
                accent = Color.rgb(46, 229, 157); rim = violet; coreCol = white; break;
            case "transcribing":
            case "thinking":
            case "working":
                accent = Color.rgb(255, 195, 77); rim = pri; coreCol = Color.rgb(255, 244, 205); break;
            case "speaking":
                accent = pri; rim = violet; coreCol = white; break;
            case "offline":
                accent = Color.rgb(255, 179, 0); rim = violet; coreCol = Color.rgb(255, 225, 160); break;
            case "fault":
            case "error":
                accent = Color.rgb(255, 59, 48); rim = Color.rgb(255, 140, 120); coreCol = Color.rgb(255, 190, 185); break;
            default:
                accent = pri; rim = violet; coreCol = white; break;
        }
    }

    public void setLevel(float lv) { level = Math.max(0f, Math.min(1f, lv)); }
    public void setPower(int pct) { powerPct = pct; }
    public void setMuted(boolean m) { muted = m; }
    public float getFps() { return frozen ? 0f : measuredFps; }

    public void setFrozen(boolean f) {
        frozen = f;
        removeCallbacks(tick);
        if (!f && isAttachedToWindow() && getWindowVisibility() == VISIBLE) {
            lastFrameMs = System.currentTimeMillis();
            post(tick);
        }
        invalidate();
    }

    private boolean active() {
        return mode.equals("listening") || mode.equals("thinking")
            || mode.equals("transcribing") || mode.equals("speaking");
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(tick);
        post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        removeCallbacks(tick);
        if (visibility == VISIBLE && isAttachedToWindow()) post(tick);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth();
        int h = getHeight();
        if (w <= 10 || h <= 10) return;

        float cx = w * 0.5f;
        float cy = h * 0.47f;
        float R = Math.min(w, h) * 0.30f;
        float t = (System.currentTimeMillis() - bootMs) / 1000f;
        float amp = muted ? 0f : smooth;
        float pulse = 1f + (active() ? 0.03f : 0.014f) * (float) Math.sin(t * (active() ? 3.2 : 1.5)) + amp * 0.08f;

        // Ambient bloom: cyan core + violet outer halo (reference mobile orb)
        fill.setShader(new RadialGradient(cx, cy, R * 2.2f,
            new int[]{argb(accent, active() ? 55 : 40), argb(rim, 26), argb(accent, 0)},
            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, R * 2.2f, fill);
        fill.setShader(null);

        // Expanding ripple on state change
        float rip = t - rippleT;
        if (rip >= 0f && rip < 1.4f) {
            stroke.setStrokeWidth(dp(1.5f));
            stroke.setColor(argb(accent, (int) ((1f - rip / 1.4f) * 150)));
            c.drawCircle(cx, cy, R * (1.05f + rip / 1.4f * 1.15f), stroke);
        }

        // Corner brackets + top/bottom telemetry
        float pad = Math.min(w, h) * 0.04f;
        float br = Math.min(w, h) * 0.075f;
        stroke.setStrokeWidth(dp(1.2f));
        stroke.setColor(argb(accent, 140));
        float L = pad, T = pad, Rgt = w - pad, B = h - pad;
        c.drawLine(L, T, L + br, T, stroke); c.drawLine(L, T, L, T + br, stroke);
        c.drawLine(Rgt - br, T, Rgt, T, stroke); c.drawLine(Rgt, T, Rgt, T + br, stroke);
        c.drawLine(L, B - br, L, B, stroke); c.drawLine(L, B, L + br, B, stroke);
        c.drawLine(Rgt - br, B, Rgt, B, stroke); c.drawLine(Rgt, B - br, Rgt, B, stroke);

        text.setTextSize(dp(9f));
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(argb(coreCol, 205));
        c.drawText("SYS//J.A.R.V.I.S.", L + dp(4), T + dp(14), text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("PWR " + (powerPct >= 0 ? powerPct + "%" : "OK"), Rgt - dp(4), T + dp(14), text);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(argb(accent, 195));
        c.drawText("MK:" + (mklv() ? "LV" : "VII") + " · " + mode.toUpperCase(Locale.US), L + dp(4), B - dp(4), text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("HEX·UK", Rgt - dp(4), B - dp(4), text);

        // Degree dial + cardinal ticks
        stroke.setStrokeWidth(dp(1f));
        stroke.setColor(argb(accent, 70));
        c.drawCircle(cx, cy, R * 1.34f * pulse, stroke);
        stroke.setColor(argb(accent, 35));
        c.drawCircle(cx, cy, R * 1.27f * pulse, stroke);
        text.setTextSize(dp(8f));
        text.setTextAlign(Paint.Align.CENTER);
        for (int deg = 0; deg < 360; deg += 30) {
            double a = Math.toRadians(deg - 90);
            boolean major = deg % 90 == 0;
            stroke.setColor(argb(major ? coreCol : accent, major ? 150 : 60));
            float r1 = R * 1.34f * pulse;
            float r2 = r1 + dp(major ? 7 : 3.5f);
            c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, stroke);
            if (major) {
                text.setColor(argb(accent, 130));
                float lr = r2 + dp(12f);
                c.drawText(String.format(Locale.US, "%03d", deg),
                    cx + (float) Math.cos(a) * lr, cy + (float) Math.sin(a) * lr + dp(3f), text);
            }
        }

        // Orbital rings (tilted ellipses)
        for (int k = 0; k < 2; k++) {
            c.save();
            c.translate(cx, cy);
            c.rotate((float) (18 + k * 40 + Math.sin(t * 0.4 + k) * 4));
            stroke.setStrokeWidth(dp(1.2f));
            stroke.setColor(argb(k == 0 ? accent : rim, 65));
            float rx = R * (1.42f + k * 0.10f), ry = R * (0.34f + k * 0.10f);
            c.drawOval(-rx, -ry, rx * 2f, ry * 2f, stroke);
            double ba = t * (0.9 + k * 0.45) + k * 2;
            float bx = (float) Math.cos(ba) * rx, by = (float) Math.sin(ba) * ry;
            dot.setColor(argb(coreCol, 220));
            c.drawCircle(bx, by, dp(2.6f), dot);
            dot.setColor(argb(accent, 50));
            c.drawCircle(bx, by, dp(8f), dot);
            c.restore();
        }

        // Floating polygon shards orbiting the sphere
        for (int i = 0; i < 10; i++) {
            double a = i / 10.0 * Math.PI * 2 + t * 0.16;
            float sx = cx + (float) Math.cos(a) * R * (1.35f + (i % 3) * 0.12f);
            float sy = cy + (float) Math.sin(a) * R * 1.0f;
            float sz = dp(3 + i % 3);
            stroke.setStrokeWidth(dp(0.9f));
            stroke.setColor(argb(rim, 130));
            c.drawLine(sx - sz, sy, sx, sy - sz, stroke);
            c.drawLine(sx, sy - sz, sx + sz, sy, stroke);
            c.drawLine(sx + sz, sy, sx - sz, sy, stroke);
        }

        // 3D rotation + perspective projection
        float cyaw = (float) Math.cos(yaw), syaw = (float) Math.sin(yaw);
        float pitch = 0.24f + 0.08f * (float) Math.sin(t * 0.35);
        float cp = (float) Math.cos(pitch), sp = (float) Math.sin(pitch);
        float[][] proj = new float[POINT_COUNT][3]; // sx, sy, depth
        for (int i = 0; i < POINT_COUNT; i++) {
            float x1 = pts[i][0] * cyaw - pts[i][2] * syaw;
            float z1 = pts[i][0] * syaw + pts[i][2] * cyaw;
            float y2 = pts[i][1] * cp - z1 * sp;
            float z2 = pts[i][1] * sp + z1 * cp;
            float persp = 2.9f / (2.9f - z2 * 0.9f);
            proj[i][0] = cx + x1 * R * pulse * persp;
            proj[i][1] = cy + y2 * R * pulse * persp;
            proj[i][2] = z2;
        }

        // Animated energy filaments (jittered plasma arcs)
        stroke.setStrokeWidth(dp(active() ? 1.1f : 0.8f));
        for (int i = 0; i < linkCount; i++) {
            int a = links[i][0], b = links[i][1];
            float depth = (proj[a][2] + proj[b][2] + 2f) / 4f;
            stroke.setColor(argb(active() ? coreCol : accent,
                (int) (18 + Math.max(0f, depth) * (active() ? 95 : 50))));
            float jitter = (float) Math.sin(t * 6 + i * 1.7) * dp(active() ? 4 : 1.8f);
            float mx = (proj[a][0] + proj[b][0]) / 2f + jitter;
            float my = (proj[a][1] + proj[b][1]) / 2f - jitter;
            stroke.setStrokeWidth(dp(active() ? 1.1f : 0.8f));
            // Quadratic curve approximation via two segments
            c.drawLine(proj[a][0], proj[a][1], mx, my, stroke);
            c.drawLine(mx, my, proj[b][0], proj[b][1], stroke);
        }

        // Particle field (depth-shaded, violet back rim, bright core front)
        for (int i = 0; i < POINT_COUNT; i++) {
            float depth = (proj[i][2] + 1.05f) / 2.1f;
            float alpha = 0.18f + Math.max(0f, Math.min(1f, depth)) * (active() ? 0.80f : 0.66f);
            float shimmer = 0.72f + 0.28f * (float) Math.sin(t * 2.2 + pts[i][3]);
            boolean big = i % 13 == 0;
            float rad = dp(big ? 2.2f : 1.15f) * (0.75f + depth * 0.6f);
            int col = proj[i][2] > 0.45f ? coreCol : (proj[i][2] < -0.35f ? rim : accent);
            dot.setColor(argb(col, (int) (alpha * shimmer * 255)));
            c.drawCircle(proj[i][0], proj[i][1], rad, dot);
            if (big && proj[i][2] > 0.1f) {
                dot.setColor(argb(accent, (int) (alpha * 45)));
                c.drawCircle(proj[i][0], proj[i][1], rad * 3f, dot);
            }
        }

        // Core flare
        float cr = R * (0.16f + 0.03f * (float) Math.sin(t * 2.6) + amp * 0.06f);
        fill.setShader(new RadialGradient(cx, cy, cr * 2.4f,
            new int[]{argb(coreCol, active() ? 180 : 120), argb(accent, 55), argb(accent, 0)},
            new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, cr * 2.4f, fill);
        fill.setShader(null);
        for (int k = 0; k < 2; k++) {
            float phase = (t * 0.5f + k * 0.5f) % 1f;
            stroke.setStrokeWidth(dp(1f));
            stroke.setColor(argb(accent, (int) ((1f - phase) * 85)));
            c.drawCircle(cx, cy, R * (0.28f + phase * 0.95f), stroke);
        }

        // Audio-reactive waveform strip
        int n = 36;
        float bw = Math.max(dp(3f), Math.min(dp(8f), (w - 2 * pad - dp(16f)) / n));
        float wx0 = cx - (n * bw) * 0.5f;
        float wy = B - dp(16f);
        float mid = (n - 1) / 2f;
        for (int i = 0; i < n; i++) {
            float env = (float) Math.pow(1.0f - Math.abs(i - mid) / mid, 0.7f);
            float shimmer = 0.55f + 0.45f * (float) Math.sin(t * 5.2 + i * 0.7);
            float idleH = 2f + 2f * (float) Math.sin(t * 2.0 + i * 0.6);
            float bh = muted ? 2f : Math.max(2f, Math.min(dp(20f), idleH + dp(18f) * amp * env * shimmer));
            dot.setColor(argb(amp > 0.05f && bh > dp(8f) ? coreCol : accent, muted ? 60 : (amp > 0.05f ? 210 : 95)));
            c.drawRect(wx0 + i * bw, wy - bh, wx0 + i * bw + bw - dp(1.2f), wy, dot);
        }
    }

    private boolean mklv() { return "mklv".equals(theme); }
    private float dp(float v) { return getResources().getDisplayMetrics().density * v; }
    private static int argb(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)),
            Color.red(color), Color.green(color), Color.blue(color));
    }
}
