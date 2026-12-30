package com.ironjarvis.deck;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Iterator;

/** Native command deck tab: live orb, greeting, quick actions, and service cards. */
public final class DeckPanel {
    public interface Callback {
        void onDeckAction(String action);
    }

    private final Context ctx;
    private final Callback cb;
    private final ScrollView scroll;
    private final McuHudView orb;
    private final TextView greeting;
    private final TextView statePill;
    private final TextView detailText;
    private final TextView svcSummary;
    private final LinearLayout svcList;
    private final TextView voiceInfo;
    private final TextView weatherText;
    private final Button onlineButton;

    public DeckPanel(Context ctx, Callback cb) {
        this.ctx = ctx;
        this.cb = cb;
        Prefs prefs = new Prefs(ctx);

        scroll = new ScrollView(ctx);
        scroll.setBackgroundColor(UiKit.col(ctx, R.color.bg_deep));
        LinearLayout root = UiKit.col(ctx);
        root.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 12), UiKit.dp(ctx, 14), UiKit.dp(ctx, 24));
        scroll.addView(root);

        LinearLayout hero = UiKit.row(ctx);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 12), UiKit.dp(ctx, 12), UiKit.dp(ctx, 12));
        hero.setBackground(UiKit.bg(ctx, UiKit.col(ctx, R.color.mcu_panel), UiKit.col(ctx, R.color.mcu_edge), 14));
        orb = new McuHudView(ctx);
        orb.setState("idle");
        hero.addView(orb, new LinearLayout.LayoutParams(UiKit.dp(ctx, 150), UiKit.dp(ctx, 150)));

        LinearLayout heroCol = UiKit.col(ctx);
        LinearLayout.LayoutParams heroColLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        heroColLp.setMargins(UiKit.dp(ctx, 12), 0, 0, 0);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int hour = cal.get(java.util.Calendar.HOUR_OF_DAY);
        String sal = hour < 12 ? "Good morning" : (hour < 18 ? "Good afternoon" : "Good evening");
        greeting = UiKit.tv(ctx, sal + ", " + prefs.userName(), 16.5f, UiKit.col(ctx, R.color.text));
        greeting.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        statePill = UiKit.pill(ctx, "IDLE", UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.cyan));
        detailText = UiKit.tv(ctx, "Connecting to local stack…", 12.5f, UiKit.col(ctx, R.color.muted));
        detailText.setMaxLines(4);
        LinearLayout pillRow = UiKit.row(ctx);
        pillRow.addView(statePill, UiKit.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 8, ctx));
        onlineButton = UiKit.btn(ctx, "Refresh", UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.cyan), UiKit.col(ctx, R.color.stroke));
        onlineButton.setTextSize(11f);
        onlineButton.setMinimumHeight(UiKit.dp(ctx, 30));
        onlineButton.setMinHeight(0);
        onlineButton.setPadding(UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 10), 0);
        onlineButton.setOnClickListener(v -> cb.onDeckAction("refresh"));
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        refLp.setMargins(UiKit.dp(ctx, 6), UiKit.dp(ctx, 8), 0, UiKit.dp(ctx, 8));
        pillRow.addView(onlineButton, refLp);

        heroCol.addView(greeting);
        heroCol.addView(pillRow);
        heroCol.addView(detailText);
        hero.addView(heroCol, heroColLp);
        root.addView(hero, bottomMargin(10));

        LinearLayout wxCard = card("DESK · WEATHER");
        weatherText = UiKit.mono(ctx, "Connecting to Open-Meteo…", 12f, UiKit.col(ctx, R.color.text));
        weatherText.setTextIsSelectable(true);
        wxCard.addView(weatherText);
        root.addView(wxCard, bottomMargin(10));

        root.addView(sectionLabel("Quick actions"), bottomMargin(4));
        addActionRow(root, new String[][]{
            {"Screen Sharing", "focus"}, {"Memories", "memories"}, {"Language", "language"}
        });
        addActionRow(root, new String[][]{
            {"Self-heal", "selfheal"}, {"Briefing", "briefing"}, {"System", "system"}
        });
        addActionRow(root, new String[][]{
            {"Fix conn", "fix"}, {"Server URL", "settings"}, {"Docs", "docs"}
        });

        root.addView(sectionLabel("Stack services"), bottomMargin(4));
        LinearLayout svcCard = card();
        svcSummary = UiKit.tv(ctx, "Checking services…", 12.5f, UiKit.col(ctx, R.color.text));
        svcList = UiKit.col(ctx);
        svcCard.addView(svcSummary);
        svcCard.addView(svcList, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0, ctx));
        root.addView(svcCard, bottomMargin(10));

        root.addView(sectionLabel("Voice & local STT"), bottomMargin(4));
        LinearLayout vCard = card();
        voiceInfo = UiKit.tv(ctx, "Hex STT · checking…", 12.5f, UiKit.col(ctx, R.color.muted));
        voiceInfo.setTextIsSelectable(true);
        vCard.addView(voiceInfo);
        root.addView(vCard);
    }

    public View getView() {
        return scroll;
    }

    public McuHudView getOrb() {
        return orb;
    }

    public void setWeather(JSONObject w) {
        if (w == null || !w.optBoolean("ok", false)) {
            weatherText.setText("Weather unavailable offline.");
            return;
        }
        weatherText.setText(w.optDouble("temperature_c", -999) + "°C · " + w.optString("condition", "—")
            + " — " + w.optString("location", "—") + "\nFeels " + w.optDouble("feels_like_c", -999)
            + "°C · H " + w.optInt("humidity_pct", 0) + "% · " + w.optString("provider", "Open-Meteo"));
    }

    public void update(JarvisFsm.Snapshot fsm, boolean online, JSONObject health, JSONObject status,
                       String ttsSummary, int powerPct) {
        Calendar cal = Calendar.getInstance();
        int h = cal.get(Calendar.HOUR_OF_DAY);
        String salutation = h < 12 ? "Good morning, sir." : h < 18 ? "Good afternoon, sir." : "Good evening, sir.";
        greeting.setText(online ? salutation : "Standing by, sir.");

        String orbState = fsm != null ? fsm.mode() : "idle";
        String orbDetail = fsm != null ? fsm.detail : "";
        if (fsm == null && health != null && health.optJSONObject("orb") != null) {
            orbDetail = health.optJSONObject("orb").optString("detail", "");
        }
        if (orbDetail.length() == 0 && status != null && status.optJSONObject("orb") != null) {
            orbDetail = status.optJSONObject("orb").optString("detail", "");
        }
        orb.setState(orbState);
        orb.setPower(powerPct);
        boolean busy = "working".equals(orbState) || "thinking".equals(orbState)
            || "transcribing".equals(orbState) || "listening".equals(orbState);
        statePill.setText(busy ? "● THINKING…" : "● " + orbState.toUpperCase());
        int accent = stateColor(orbState);
        statePill.setTextColor(accent);
        detailText.setText(busy ? "Processing request…"
            : orbDetail.length() > 0 ? orbDetail
            : online ? "Systems nominal, sir · local HUD on loopback."
                     : "HUD server unreachable — open Fix conn.");

        if (health != null) {
            JSONObject services = health.optJSONObject("services");
            int total = 0, healthy = 0;
            if (services != null) {
                Iterator<String> it = services.keys();
                while (it.hasNext()) {
                    String st = services.optJSONObject(it.next()) != null
                        ? services.optJSONObject(it.next()).optString("state", "") : "";
                    total++;
                    if ("ok".equals(st) || "auth-required".equals(st)) healthy++;
                }
            }
            double uptime = health.optDouble("uptime_s", 0);
            String upStr = uptime >= 3600 ? String.format(java.util.Locale.US, "%.1fh", uptime / 3600.0)
                : String.format(java.util.Locale.US, "%.0fm", uptime / 60.0);
            svcSummary.setText(healthy + " / " + total + " services ready · HUD v" + health.optString("version", "?")
                + " · uptime " + upStr);
            svcList.removeAllViews();
            if (services != null) {
                int count = 0;
                Iterator<String> it = services.keys();
                while (it.hasNext() && count < 12) {
                    String name = it.next();
                    JSONObject s = services.optJSONObject(name);
                    if (s != null) svcList.addView(serviceRow(name, s), bottomMargin(4));
                    count++;
                }
            }
        } else {
            svcSummary.setText(online ? "Loading service probes…" : "No service data — tap Fix conn.");
        }

        if (health != null && health.optJSONObject("voice") != null) {
            JSONObject voice = health.optJSONObject("voice");
            JSONObject stt = voice.optJSONObject("stt");
            String sttState = stt != null ? stt.optString("state", "?") : "?";
            String sttModel = stt != null ? stt.optString("model", "Parakeet") : "Parakeet";
            String wake = voice.optString("wake_word", "jarvis");
            boolean listening = voice.optBoolean("listening", false);
            voiceInfo.setText("STT: Hex · " + sttModel + " (" + sttState + ")\n"
                + "Wake watch: " + (voice.optBoolean("enabled", false) ? "enabled" : "manual PTT")
                + (listening ? " · receiving" : "") + " · wake word '" + wake + "'\n"
                + "TTS: " + ttsSummary);
        } else {
            voiceInfo.setText("STT: Hex (local Parakeet)\nTTS: " + ttsSummary);
        }
    }

    private LinearLayout serviceRow(String name, JSONObject s) {
        LinearLayout row = UiKit.row(ctx);
        row.setPadding(UiKit.dp(ctx, 8), UiKit.dp(ctx, 6), UiKit.dp(ctx, 8), UiKit.dp(ctx, 6));
        row.setBackground(UiKit.bg(ctx, UiKit.col(ctx, R.color.panel_alt), 0, 8));
        String st = s.optString("state", "?");
        int color = stateColor(st);
        TextView dot = UiKit.tv(ctx, "● ", 12f, color);
        row.addView(dot);
        TextView title = UiKit.tv(ctx, name + "  ", 13f, UiKit.col(ctx, R.color.text));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        row.addView(title);
        String role = s.optString("role", "");
        TextView meta = UiKit.tv(ctx, role.length() > 0 ? role : s.optString("url", ""), 11f, UiKit.col(ctx, R.color.muted));
        meta.setSingleLine(true);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        metaLp.setMargins(UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 6), 0);
        row.addView(meta, metaLp);
        String badgeText = st;
        if (s.has("latency_ms") && !s.isNull("latency_ms")) {
            badgeText += " " + s.optInt("latency_ms") + "ms";
        }
        TextView badge = UiKit.tv(ctx, badgeText, 11f, color);
        row.addView(badge);
        return row;
    }

    private void addActionRow(LinearLayout parent, String[][] specs) {
        LinearLayout row = UiKit.row(ctx);
        for (int i = 0; i < specs.length; i++) {
            final String action = specs[i][1];
            Button b = UiKit.btn(ctx, specs[i][0], UiKit.col(ctx, R.color.panel), UiKit.col(ctx, R.color.cyan_soft), UiKit.col(ctx, R.color.stroke));
            b.setOnClickListener(v -> cb.onDeckAction(action));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dp(ctx, 46), 1f);
            lp.setMargins(UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3));
            row.addView(b, lp);
        }
        parent.addView(row);
    }

    private LinearLayout card() {
        return card(null);
    }

    private LinearLayout card(String title) {
        LinearLayout l = UiKit.col(ctx);
        l.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 12), UiKit.dp(ctx, 12), UiKit.dp(ctx, 12));
        l.setBackground(UiKit.bg(ctx, UiKit.col(ctx, R.color.mcu_panel), UiKit.col(ctx, R.color.mcu_edge), 12));
        if (title != null) {
            TextView t = UiKit.tv(ctx, title, 11f, UiKit.col(ctx, R.color.cyan));
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            t.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
            l.addView(t);
        }
        return l;
    }

    private TextView sectionLabel(String s) {
        TextView t = UiKit.tv(ctx, s.toUpperCase(), 11.5f, UiKit.col(ctx, R.color.cyan));
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.08f);
        t.setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 2));
        return t;
    }

    private LinearLayout.LayoutParams bottomMargin(int dp) {
        return UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, dp, ctx);
    }

    static int stateColor(Context ctx, String st) {
        if (st == null) return UiKit.col(ctx, R.color.muted);
        switch (st.toLowerCase()) {
            case "ok":
            case "idle":
                return UiKit.col(ctx, R.color.ok);
            case "auth-required":
                return UiKit.col(ctx, R.color.cyan);
            case "working":
            case "listening":
            case "transcribing":
            case "thinking":
                return UiKit.col(ctx, R.color.mcu_gold);
            case "waiting":
            case "degraded":
            case "unresponsive":
                return UiKit.col(ctx, R.color.warn);
            case "offline":
            case "down":
            case "error":
            default:
                return st.equals("error") || st.equals("down") ? UiKit.col(ctx, R.color.err) : UiKit.col(ctx, R.color.muted);
        }
    }

    private int stateColor(String st) {
        return stateColor(ctx, st);
    }
}
