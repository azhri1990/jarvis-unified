package com.ironjarvis.deck;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public final class UiKit {
    private UiKit() {}

    public static int dp(Context ctx, float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static int col(Context ctx, int resId) {
        return ctx.getColor(resId);
    }

    public static GradientDrawable bg(Context ctx, int fillColor, int strokeColor, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fillColor);
        g.setCornerRadius(ctx.getResources().getDisplayMetrics().density * radiusDp);
        if (strokeColor != 0) {
            g.setStroke(dp(ctx, 1), strokeColor);
        }
        return g;
    }

    public static TextView tv(Context ctx, String s, float sp, int color) {
        TextView t = new TextView(ctx);
        t.setText(s == null ? "" : s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setFontFeatureSettings("kern");
        t.setIncludeFontPadding(true);
        return t;
    }

    public static TextView mono(Context ctx, String s, float sp, int color) {
        TextView t = tv(ctx, s, sp, color);
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    public static Button btn(Context ctx, String label, int fill, int fg, int stroke) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(dp(ctx, 40));
        b.setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6));
        b.setBackground(bg(ctx, fill, stroke, 8));
        b.setStateListAnimator(null);
        return b;
    }

    public static LinearLayout col(Context ctx) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context ctx) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h, float l, float t, float r, float b, Context ctx) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(ctx, l), dp(ctx, t), dp(ctx, r), dp(ctx, b));
        return p;
    }

    public static LinearLayout.LayoutParams weightLp(float weight, Context ctx, int leftRightMarginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        int m = dp(ctx, leftRightMarginDp);
        p.setMargins(m, dp(ctx, 4), m, dp(ctx, 4));
        return p;
    }

    public static View divider(Context ctx, int color) {
        View v = new View(ctx);
        v.setBackgroundColor(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1))));
        return v;
    }

    public static TextView pill(Context ctx, String label, int bgColor, int fgColor) {
        TextView t = tv(ctx, label, 11f, fgColor);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        t.setBackground(bg(ctx, bgColor, fgColor, 14));
        return t;
    }

    public static void toast(Context ctx, String msg) {
        String safe = msg == null ? "" : msg;
        Toast.makeText(ctx.getApplicationContext(), safe, Toast.LENGTH_SHORT).show();
    }
}
