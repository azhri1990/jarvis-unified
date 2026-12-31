package com.ironjarvis.deck;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/** System tab: diagnostics, docs, saved servers, clear actions. */
public final class SystemPanel {
    public interface Callback {
        void onSystemAction(String action);
    }

    private final Context ctx;
    private final Callback cb;
    private final ScrollView scroll;
    private final TextView versionLine;
    private final TextView diagText;
    private final TextView mcuText;
    private final TextView metricsText;
    private final Button themeButton;
    private final Button focusButton;
    private final TextView serversText;
    private final TextView lastHealthText;

    public SystemPanel(Context ctx, Callback cb) {
        this.ctx = ctx;
        this.cb = cb;

        scroll = new ScrollView(ctx);
        scroll.setBackgroundColor(UiKit.col(ctx, R.color.bg_deep));
        LinearLayout root = UiKit.col(ctx);
        root.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 12), UiKit.dp(ctx, 14), UiKit.dp(ctx, 24));
        scroll.addView(root);

        TextView title = UiKit.tv(ctx, "System & Diagnostics", 18f, UiKit.col(ctx, R.color.cyan_soft));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title, bottomMargin(8));

        versionLine = UiKit.tv(ctx, "J.A.R.V.I.S. UNIFIED CORE · Device Telemetry v" + VersionInfo.VERSION_NAME, 12.5f, UiKit.col(ctx, R.color.muted));
        root.addView(versionLine, bottomMargin(8));

        LinearLayout diagCard = card("Diagnostics");
        diagText = UiKit.mono(ctx, "No diagnostics yet.", 11.5f, UiKit.col(ctx, R.color.text));
        diagText.setTextIsSelectable(true);
        diagCard.addView(diagText);
        root.addView(diagCard, bottomMargin(8));

        LinearLayout mcuCard = card("MCU Core · telemetry & trace");
        mcuText = UiKit.mono(ctx, "Initializing…", 11f, UiKit.col(ctx, R.color.cyan_soft));
        mcuText.setTextIsSelectable(true);
        mcuCard.addView(mcuText);
        root.addView(mcuCard, bottomMargin(8));

        LinearLayout perfCard = card("Device metrics · honest readout");
        metricsText = UiKit.mono(ctx, "Sampling…", 11.5f, UiKit.col(ctx, R.color.cyan_soft));
        metricsText.setTextIsSelectable(true);
        perfCard.addView(metricsText);
        root.addView(perfCard, bottomMargin(8));

        LinearLayout actions = UiKit.row(ctx);
        addAction(actions, "Refresh", "refresh");
        addAction(actions, "Self-heal", "selfheal");
        addAction(actions, "MCU reset", "mcu-reset");
        root.addView(actions, bottomMargin(8));
        LinearLayout docsRow = UiKit.row(ctx);
        addAction(docsRow, "Docs", "docs");
        addAction(docsRow, "Fix conn", "fix");
        addAction(docsRow, "Recheck", "refresh");
        root.addView(docsRow, bottomMargin(8));
        LinearLayout skillRow = UiKit.row(ctx);
        addAction(skillRow, "Memory", "memory");
        addAction(skillRow, "Skill forge", "skills");
        addAction(skillRow, "Quick acts", "quick-actions");
        root.addView(skillRow, bottomMargin(8));
        LinearLayout actions2 = UiKit.row(ctx);
        addAction(actions2, "Copy start", "copy-start");
        addAction(actions2, "Open Termux", "open-termux");
        addAction(actions2, "Settings", "settings");
        root.addView(actions2, bottomMargin(8));
        LinearLayout themeRow = UiKit.row(ctx);
        themeButton = UiKit.btn(ctx, "Theme: MK VII", UiKit.col(ctx, R.color.mcu_panel),
            UiKit.col(ctx, R.color.mcu_gold), UiKit.col(ctx, R.color.mcu_edge));
        themeButton.setOnClickListener(v -> cb.onSystemAction("theme"));
        themeRow.addView(themeButton, UiKit.weightLp(1f, ctx, 2));
        focusButton = UiKit.btn(ctx, "Focus mode: OFF", UiKit.col(ctx, R.color.mcu_panel),
            UiKit.col(ctx, R.color.cyan), UiKit.col(ctx, R.color.mcu_edge));
        focusButton.setOnClickListener(v -> cb.onSystemAction("focus"));
        focusButton.setLayoutParams(UiKit.weightLp(1f, ctx, 2));
        themeRow.addView(focusButton);
        root.addView(themeRow, bottomMargin(8));
        LinearLayout reportRow = UiKit.row(ctx);
        addAction(reportRow, "Device report", "device-report");
        addAction(reportRow, "Briefing", "briefing");
        addAction(reportRow, "Stack map", "stack-map");
        root.addView(reportRow, bottomMargin(8));
        LinearLayout evoRow = UiKit.row(ctx);
        addAction(evoRow, "Index", "index");
        addAction(evoRow, "Cyber scan", "cyber");
        addAction(evoRow, "Draft", "draft");
        root.addView(evoRow, bottomMargin(8));
        LinearLayout govRow = UiKit.row(ctx);
        addAction(govRow, "Tasks", "tasks");
        addAction(govRow, "Approvals", "approvals");
        addAction(govRow, "Undo", "undo");
        root.addView(govRow, bottomMargin(8));

        LinearLayout srvCard = card("Saved servers");
        serversText = UiKit.mono(ctx, "[]", 11.5f, UiKit.col(ctx, R.color.text));
        serversText.setTextIsSelectable(true);
        srvCard.addView(serversText);
        root.addView(srvCard, bottomMargin(8));

        LinearLayout lhCard = card("Last health");
        lastHealthText = UiKit.mono(ctx, "No health check yet.", 11.5f, UiKit.col(ctx, R.color.text));
        lastHealthText.setTextIsSelectable(true);
        lhCard.addView(lastHealthText);
        root.addView(lhCard, bottomMargin(8));

        LinearLayout clear = UiKit.row(ctx);
        addAction(clear, "Clear web data", "clear-web");
        addAction(clear, "Clear servers", "clear-servers");
        root.addView(clear);
    }

    public View getView() {
        return scroll;
    }

    public void update(String diagnosticsJson, String savedServersJson, String lastHealthJson,
                       String mcuTelemetry, String theme, String metrics, boolean focusOn) {
        themeButton.setText("Theme: " + (theme == null ? "MK VII" : theme.toUpperCase()));
        focusButton.setText("Focus mode: " + (focusOn ? "ON" : "OFF"));
        metricsText.setText(metrics == null || metrics.length() == 0 ? "Sampling…" : metrics);
        diagText.setText(diagnosticsJson == null || diagnosticsJson.length() == 0 ? "No diagnostics yet." : diagnosticsJson);
        serversText.setText(savedServersJson == null || savedServersJson.length() == 0 ? "[]" : savedServersJson);
        lastHealthText.setText(lastHealthJson == null || lastHealthJson.length() == 0 ? "No health check yet." : lastHealthJson);
        mcuText.setText(mcuTelemetry == null || mcuTelemetry.length() == 0 ? "Initializing…" : mcuTelemetry);
    }

    private LinearLayout card(String title) {
        LinearLayout l = UiKit.col(ctx);
        l.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 12), UiKit.dp(ctx, 12), UiKit.dp(ctx, 12));
        l.setBackground(UiKit.bg(ctx, UiKit.col(ctx, R.color.panel), UiKit.col(ctx, R.color.stroke), 12));
        TextView t = UiKit.tv(ctx, title, 13f, UiKit.col(ctx, R.color.cyan));
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        l.addView(t);
        return l;
    }

    private void addAction(LinearLayout row, String label, String action) {
        Button b = UiKit.btn(ctx, label, UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.cyan), UiKit.col(ctx, R.color.stroke));
        b.setMinimumHeight(UiKit.dp(ctx, 34));
        b.setTextSize(11.5f);
        b.setOnClickListener(v -> cb.onSystemAction(action));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(UiKit.dp(ctx, 3), 0, UiKit.dp(ctx, 3), 0);
        row.addView(b, lp);
    }

    private LinearLayout.LayoutParams bottomMargin(int dp) {
        return UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, dp, ctx);
    }
}
