package com.ironjarvis.deck;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

/**
 * Cinematic MCU arc-reactor HUD (Mark VII / Mark LV live theming).
 * Visual grammar inspired by J.A.R.V.I.S. Mk. LV: every moving element maps to
 * real state — ring speed follows state, spectrum ring and waveform follow audio level.
 * Adaptive frame rate (30 fps idle, 45 fps active), hardware layer, zero assets.
 */
public class McuHudView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    private String theme = "mk7";
    private String mode = "idle";
    private int accent = Color.rgb(0, 229, 255);
    private int core = Color.rgb(158, 248, 255);
    private int powerPct = -1;
    private float level = 0f;
    private float smooth = 0f;
    private boolean muted = false;
    private boolean frozen = false;
    private float measuredFps = 0f;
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
        bar.setStyle(Paint.Style.FILL);
        bar.setStrokeWidth(dp(2.2f));
        bar.setStrokeCap(Paint.Cap.ROUND);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);
        text.setTextAlign(Paint.Align.CENTER);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        resolvePalette();
    }

    public void setTheme(String next) {
        String t = "mklv".equals(next) ? "mklv" : "mk7";
        if (t.equals(theme)) return;
        theme = t;
        resolvePalette();
        invalidate();
    }

    public void setState(String next) {
        String m = next == null ? "idle" : next.toLowerCase(Locale.US);
        if (m.equals(mode)) return;
        mode = m;
        resolvePalette();
        invalidate();
    }

    private void resolvePalette() {
        boolean lv = "mklv".equals(theme);
        int pri = lv ? Color.rgb(255, 195, 77) : Color.rgb(0, 229, 255);
        int white = lv ? Color.rgb(255, 244, 210) : Color.rgb(158, 248, 255);
        switch (mode) {
            case "listening":
                accent = lv ? Color.rgb(255, 205, 95) : Color.rgb(46, 229, 157);
                core = lv ? Color.rgb(255, 248, 220) : Color.rgb(190, 255, 225);
                break;
            case "transcribing":
            case "thinking":
            case "working":
                accent = lv ? Color.rgb(255, 165, 48) : Color.rgb(255, 195, 77);
                core = Color.rgb(255, 244, 205);
                break;
            case "speaking":
                accent = pri;
                core = white;
                break;
            case "offline":
                accent = Color.rgb(255, 179, 0);
                core = Color.rgb(255, 225, 160);
                break;
            case "fault":
            case "error":
                accent = Color.rgb(255, 59, 48);
                core = Color.rgb(255, 190, 185);
                break;
            default:
                accent = pri;
                core = white;
                break;
        }
    }

    public void setLevel(float lv) {
        level = Math.max(0f, Math.min(1f, lv));
    }

    public void setPower(int pct) {
        powerPct = pct;
    }

    public void setMuted(boolean m) {
        muted = m;
    }

    /** Focus mode: stop the frame tick entirely (0% animation GPU/CPU while active). */
    public void setFrozen(boolean f) {
        frozen = f;
        removeCallbacks(tick);
        if (!f && isAttachedToWindow() && getWindowVisibility() == VISIBLE) {
            lastFrameMs = System.currentTimeMillis();
            post(tick);
        }
        invalidate();
    }

    public float getFps() {
        return frozen ? 0f : measuredFps;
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
        float r = Math.min(w, h) * 0.29f;
        float t = (System.currentTimeMillis() - bootMs) / 1000f;
        float amp = muted ? 0f : smooth;
        float lift = 1f + 0.55f * amp + (mode.equals("speaking") ? 0.18f : 0f);
        float pulse = 1f + 0.026f * (float) Math.sin(t * (active() ? 3.8 : 1.7)) + amp * 0.12f;

        // 1. Concentrated two-layer atmosphere (not a wide flat fog)
        for (float[] gl : new float[][]{{r * 0.70f, 0.30f}, {r * 0.34f, 0.34f}}) {
            int a = Math.min(240, (int) (gl[1] * 255 * lift));
            fill.setShader(new RadialGradient(cx, cy, gl[0],
                new int[]{argb(accent, a), argb(accent, (int) (a * 0.52)),
                    argb(accent, (int) (a * 0.18)), argb(accent, 0)},
                new float[]{0f, 0.45f, 0.78f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, gl[0], fill);
            fill.setShader(null);
        }

        // 2. Corner brackets at canvas scale + broken crosshair framing the core
        float pad = Math.min(w, h) * 0.04f;
        float br = Math.min(w, h) * 0.075f;
        stroke.setStrokeWidth(dp(1.4f));
        stroke.setColor(argb(accent, 150));
        float L = pad, T = pad, R = w - pad, B = h - pad;
        c.drawLine(L, T, L + br, T, stroke); c.drawLine(L, T, L, T + br, stroke);
        c.drawLine(R - br, T, R, T, stroke); c.drawLine(R, T, R, T + br, stroke);
        c.drawLine(L, B - br, L, B, stroke); c.drawLine(L, B, L + br, B, stroke);
        c.drawLine(R - br, B, R, B, stroke); c.drawLine(R, B - br, R, B, stroke);

        float gap = r * 0.66f;
        stroke.setStrokeWidth(dp(1f));
        stroke.setColor(argb(accent, 55));
        c.drawLine(L + dp(6), cy, cx - gap, cy, stroke);
        c.drawLine(cx + gap, cy, R - dp(6), cy, stroke);
        c.drawLine(cx, T + dp(20), cx, cy - gap, stroke);
        c.drawLine(cx, cy + gap, cx, B - dp(52), stroke);

        // 3. Header / footer telemetric readouts
        text.setTextSize(dp(9f));
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(argb(core, 210));
        c.drawText("SYS//J.A.R.V.I.S.", L + dp(4), T + dp(14), text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("PWR " + (powerPct >= 0 ? powerPct + "%" : "OK"), R - dp(4), T + dp(14), text);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(argb(accent, 200));
        c.drawText("MK:" + (mklv() ? "LV" : "VII") + " · " + mode.toUpperCase(Locale.US), L + dp(4), B - dp(4), text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("HEX·UK", R - dp(4), B - dp(4), text);

        // 4. Sparse thin outer circles (restraint makes it read expensive)
        stroke.setStrokeWidth(dp(1f));
        stroke.setColor(argb(accent, 95));
        c.drawCircle(cx, cy, r * 1.00f, stroke);
        stroke.setColor(argb(accent, 42));
        c.drawCircle(cx, cy, r * 0.93f, stroke);

        // 5. Real-level spectrum ring: 36 bars around the core
        float specR = r * 1.44f;
        for (int i = 0; i < 36; i++) {
            double ang = Math.toRadians(i * 10.0 - 90.0 - t * 3.0);
            float env = (float) Math.pow(1.0 - Math.abs(i - 17.5) / 18.0, 0.7);
            float shimmer = 0.55f + 0.45f * (float) Math.sin(t * 5.0 + i * 0.7);
            float idle = 2.5f + 1.8f * (float) Math.sin(t * 2.2 + i * 0.6);
            float len = Math.max(2f, Math.min(dp(24f), idle + dp(22f) * amp * env * shimmer));
            bar.setColor(argb(amp > 0.05 ? core : accent, amp > 0.05 ? 220 : 85));
            float x1 = cx + (float) Math.cos(ang) * specR;
            float y1 = cy + (float) Math.sin(ang) * specR;
            float x2 = cx + (float) Math.cos(ang) * (specR + len);
            float y2 = cy + (float) Math.sin(ang) * (specR + len);
            c.drawLine(x1, y1, x2, y2, bar);
        }

        // 6. Outer tri-arc ring (state-driven rotation speed)
        arc.setStrokeWidth(dp(3.2f));
        arc.setColor(argb(accent, 225));
        float rOuter = r * 1.20f;
        box.set(cx - rOuter, cy - rOuter, cx + rOuter, cy + rOuter);
        float spin = t * (active() ? 95f : 28f);
        for (int i = 0; i < 3; i++) c.drawArc(box, spin + i * 120f, 84f, false, arc);

        // 7. Counter-rotating 12-segment inner ring
        arc.setStrokeWidth(dp(2.1f));
        arc.setColor(argb(core, 195));
        float rMid = r * 1.02f;
        box.set(cx - rMid, cy - rMid, cx + rMid, cy + rMid);
        for (int i = 0; i < 12; i++) c.drawArc(box, -t * 50f + i * 30f, 14f, false, arc);

        // 8. Hexagonal containment lattice + level halo
        stroke.setStrokeWidth(dp(1.2f));
        stroke.setColor(argb(accent, 150));
        drawHex(c, cx, cy, r * 0.88f, t * 8f);
        stroke.setColor(argb(core, 110));
        drawHex(c, cx, cy, r * 0.74f, -t * 12f);
        arc.setStrokeWidth(dp(3.6f));
        arc.setColor(argb(core, 210));
        float rHalo = r * (1.34f + amp * 0.12f);
        box.set(cx - rHalo, cy - rHalo, cx + rHalo, cy + rHalo);
        float sweep = 38f + amp * 290f;
        c.drawArc(box, -90f, sweep, false, arc);
        c.drawArc(box, 90f, sweep * 0.55f, false, arc);

        // 9. Reactor core bloom + rotating triangle silhouette
        float coreR = r * 0.54f * pulse;
        fill.setShader(new RadialGradient(cx, cy, coreR,
            new int[]{Color.argb(255, Color.red(core), Color.green(core), Color.blue(core)),
                accent, argb(accent, 55)},
            new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, coreR, fill);
        fill.setShader(null);

        float triR = coreR * 0.70f;
        stroke.setStrokeWidth(dp(1.6f));
        stroke.setColor(argb(Color.rgb(5, 20, 32), 170));
        for (int i = 0; i < 3; i++) {
            double a1 = Math.toRadians(-90 + i * 120 + t * 14f);
            double a2 = Math.toRadians(-90 + ((i + 1) % 3) * 120 + t * 14f);
            c.drawLine(cx + (float) Math.cos(a1) * triR, cy + (float) Math.sin(a1) * triR,
                cx + (float) Math.cos(a2) * triR, cy + (float) Math.sin(a2) * triR, stroke);
        }
        stroke.setStrokeWidth(dp(1f));
        stroke.setColor(argb(core, 200));
        c.drawCircle(cx, cy, coreR * 1.08f, stroke);

        // 10. Audio-reactive waveform strip (center-weighted hump + shimmer)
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
            bar.setColor(argb(amp > 0.05 && bh > dp(8f) ? core : accent, muted ? 60 : (amp > 0.05 ? 210 : 95)));
            c.drawRect(wx0 + i * bw, wy - bh, wx0 + i * bw + bw - dp(1.2f), wy, bar);
        }
    }

    private boolean mklv() {
        return "mklv".equals(theme);
    }

    private void drawHex(Canvas c, float cx, float cy, float radius, double rotDeg) {
        for (int i = 0; i < 6; i++) {
            double a1 = Math.toRadians(rotDeg + i * 60);
            double a2 = Math.toRadians(rotDeg + (i + 1) * 60);
            c.drawLine(cx + (float) Math.cos(a1) * radius, cy + (float) Math.sin(a1) * radius,
                cx + (float) Math.cos(a2) * radius, cy + (float) Math.sin(a2) * radius, stroke);
        }
    }

    private float dp(float v) {
        return getResources().getDisplayMetrics().density * v;
    }

    private static int argb(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)),
            Color.red(color), Color.green(color), Color.blue(color));
    }
}
