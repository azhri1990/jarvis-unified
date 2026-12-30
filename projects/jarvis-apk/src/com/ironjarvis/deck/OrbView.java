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

/** Hardware-accelerated JARVIS arc-reactor / Thinking Orb. 30 fps tick only while attached and visible. */
public class OrbView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private String mode = "idle";
    private int accent = Color.rgb(0, 229, 255);
    private int secondary = Color.rgb(124, 235, 255);
    private float level = 0f;
    private float smoothLevel = 0f;
    private int widthPx = 0;
    private int heightPx = 0;
    private int glowColor = Color.rgb(0, 229, 255);
    private final long startMs = System.currentTimeMillis();

    private final Runnable frame = new Runnable() {
        @Override
        public void run() {
            if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) {
                return;
            }
            smoothLevel = smoothLevel * 0.72f + level * 0.28f;
            invalidate();
            postDelayed(this, 33L);
        }
    };

    public OrbView(Context context) {
        super(context);
        init();
    }

    public OrbView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        ring.setStyle(Paint.Style.STROKE);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        tick.setStyle(Paint.Style.STROKE);
        tick.setStrokeCap(Paint.Cap.ROUND);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }

    public void setMode(String next) {
        String m = next == null ? "idle" : next.toLowerCase();
        String mapped;
        switch (m) {
            case "listening":
                mapped = "listening";
                accent = Color.rgb(46, 229, 157);
                secondary = Color.rgb(160, 255, 218);
                break;
            case "working":
            case "reasoning":
            case "searching":
            case "using":
            case "compacting":
                mapped = "working";
                accent = Color.rgb(255, 179, 0);
                secondary = Color.rgb(255, 224, 130);
                break;
            case "speaking":
                mapped = "speaking";
                accent = Color.rgb(0, 229, 255);
                secondary = Color.rgb(220, 252, 255);
                break;
            case "error":
            case "offline":
                mapped = "error";
                accent = Color.rgb(255, 82, 82);
                secondary = Color.rgb(255, 160, 160);
                break;
            case "waiting":
            case "retrying":
                mapped = "waiting";
                accent = Color.rgb(255, 145, 40);
                secondary = Color.rgb(255, 200, 120);
                break;
            default:
                mapped = "idle";
                accent = Color.rgb(0, 229, 255);
                secondary = Color.rgb(124, 235, 255);
                break;
        }
        if (!mapped.equals(mode) || glowColor != accent) {
            mode = mapped;
            glowColor = accent;
            widthPx = 0; // force gradient rebuild
        }
        invalidate();
    }

    public String getMode() {
        return mode;
    }

    public void setLevel(float lv) {
        float clamped = Math.max(0f, Math.min(1f, lv));
        level = clamped;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        widthPx = w;
        heightPx = h;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(frame);
        post(frame);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(frame);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        removeCallbacks(frame);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            post(frame);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (widthPx != w || heightPx != h) {
            widthPx = w;
            heightPx = h;
        }

        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float baseR = Math.min(w, h) * 0.30f;
        float t = (System.currentTimeMillis() - startMs) / 1000f;
        float breathRate = mode.equals("listening") ? 4.2f : mode.equals("working") ? 3.4f : 1.8f;
        float breath = 1f + 0.028f * (float) Math.sin(t * breathRate) + smoothLevel * 0.10f;

        // Ambient radial glow
        int innerGlow = Color.argb(52, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor));
        fill.setShader(new RadialGradient(cx, cy, baseR * 2.2f,
            new int[]{innerGlow, Color.argb(0, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor))},
            new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, baseR * 2.2f, fill);
        fill.setShader(null);

        // Outer thin track
        ring.setStrokeWidth(dp(1.5f));
        ring.setColor(withAlpha(accent, 50));
        canvas.drawCircle(cx, cy, baseR * 1.42f, ring);

        // Level halo arc (expands with mic level)
        arc.setStrokeWidth(dp(3f));
        arc.setColor(withAlpha(secondary, 210));
        float levelR = baseR * (1.42f + smoothLevel * 0.14f);
        rect.set(cx - levelR, cy - levelR, cx + levelR, cy + levelR);
        float levelSweep = 60f + smoothLevel * 280f;
        canvas.drawArc(rect, -90f, levelSweep, false, arc);
        canvas.drawArc(rect, 90f, levelSweep * 0.65f, false, arc);

        // 36 radial calibration ticks
        tick.setStrokeWidth(dp(1.2f));
        for (int i = 0; i < 36; i++) {
            double a = Math.toRadians(i * 10.0 - t * 4.0);
            boolean major = (i % 3 == 0);
            tick.setColor(withAlpha(major ? secondary : accent, major ? 200 : 95));
            float r1 = baseR * 1.24f;
            float r2 = baseR * (major ? 1.34f : 1.29f);
            canvas.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, tick);
        }

        // Outer segmented ring (clockwise)
        arc.setStrokeWidth(dp(3.2f));
        arc.setColor(withAlpha(accent, 225));
        float rOuter = baseR * 1.14f;
        rect.set(cx - rOuter, cy - rOuter, cx + rOuter, cy + rOuter);
        float spin1 = t * (mode.equals("working") ? 95f : 32f);
        for (int i = 0; i < 3; i++) {
            canvas.drawArc(rect, spin1 + i * 120f, 82f, false, arc);
        }

        // Counter-rotating inner ring (6 segments)
        arc.setStrokeWidth(dp(2.2f));
        arc.setColor(withAlpha(secondary, 195));
        float rMid = baseR * 0.88f;
        rect.set(cx - rMid, cy - rMid, cx + rMid, cy + rMid);
        float spin2 = -t * (mode.equals("working") ? 130f : 44f);
        for (int i = 0; i < 6; i++) {
            canvas.drawArc(rect, spin2 + i * 60f, 30f, false, arc);
        }

        // Inner solid ring
        ring.setStrokeWidth(dp(1.4f));
        ring.setColor(withAlpha(secondary, 170));
        canvas.drawCircle(cx, cy, baseR * 0.72f, ring);

        // Reactor core gradient
        float coreR = baseR * 0.56f * breath;
        int cInner = Color.rgb(Math.min(255, Color.red(secondary) + 50),
            Math.min(255, Color.green(secondary) + 40), Math.min(255, Color.blue(secondary) + 20));
        fill.setShader(new RadialGradient(cx, cy, coreR,
            new int[]{cInner, accent, withAlpha(accent, 70)},
            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, coreR, fill);
        fill.setShader(null);

        // Core reticle crosshair
        tick.setStrokeWidth(dp(1f));
        tick.setColor(withAlpha(255, 230, 255, 110));
        float cr = coreR * 1.14f;
        canvas.drawLine(cx - cr, cy, cx + cr, cy, tick);
        canvas.drawLine(cx, cy - cr, cx, cy + cr, tick);
    }

    private float dp(float v) {
        return getResources().getDisplayMetrics().density * v;
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)), Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int withAlpha(int r, int g, int b, int a) {
        return Color.argb(a, r, g, b);
    }
}
