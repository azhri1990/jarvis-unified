package com.ironjarvis.deck;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Native voice tab: orb + push-to-talk / auto-stop mic + Hex STT + JARVIS TTS. */
public final class VoicePanel {
    public interface Callback {
        void onVoiceAction(String action);
    }

    private final Context ctx;
    private final Callback cb;
    private final ScrollView scroll;
    private final McuHudView orb;
    private final TextView statusText;
    private final Button micButton;
    private final Button dictateButton;
    private final Button stopTtsButton;
    private final TextView transcriptLabel;
    private final TextView transcriptText;
    private final TextView replyLabel;
    private final TextView replyText;
    private final TextView metaText;

    public VoicePanel(Context ctx, Callback cb) {
        this.ctx = ctx;
        this.cb = cb;

        scroll = new ScrollView(ctx);
        scroll.setBackgroundColor(UiKit.col(ctx, R.color.bg_deep));
        LinearLayout root = UiKit.col(ctx);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 14), UiKit.dp(ctx, 24));
        scroll.addView(root);

        TextView title = UiKit.tv(ctx, "Voice Link", 18f, UiKit.col(ctx, R.color.cyan_soft));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(title, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 8, ctx));

        orb = new McuHudView(ctx);
        orb.setState("idle");
        root.addView(orb, new LinearLayout.LayoutParams(UiKit.dp(ctx, 220), UiKit.dp(ctx, 220)));

        statusText = UiKit.tv(ctx, "Ready · tap to speak", 13.5f, UiKit.col(ctx, R.color.cyan));
        statusText.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(statusText, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 6, 0, 12, ctx));

        micButton = UiKit.btn(ctx, "TAP TO SPEAK", android.graphics.Color.rgb(0, 48, 58), UiKit.col(ctx, R.color.cyan_soft), UiKit.col(ctx, R.color.cyan));
        micButton.setTextSize(15f);
        micButton.setMinimumHeight(UiKit.dp(ctx, 52));
        micButton.setOnClickListener(v -> cb.onVoiceAction("toggle-mic"));
        root.addView(micButton, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 8, ctx));

        LinearLayout row = UiKit.row(ctx);
        dictateButton = UiKit.btn(ctx, "Dictate", UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.cyan), UiKit.col(ctx, R.color.stroke));
        dictateButton.setOnClickListener(v -> cb.onVoiceAction("dictate"));
        stopTtsButton = UiKit.btn(ctx, "Stop speech", UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.gold), UiKit.col(ctx, R.color.stroke));
        stopTtsButton.setOnClickListener(v -> cb.onVoiceAction("stop-tts"));
        dictateButton.setLayoutParams(UiKit.weightLp(1f, ctx, 2));
        stopTtsButton.setLayoutParams(UiKit.weightLp(1f, ctx, 2));
        row.addView(dictateButton);
        row.addView(stopTtsButton);
        root.addView(row, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 12, ctx));

        transcriptLabel = UiKit.tv(ctx, "YOU SAID", 11f, UiKit.col(ctx, R.color.cyan));
        transcriptLabel.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(transcriptLabel, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 4, ctx));
        transcriptText = UiKit.tv(ctx, "Awaiting input…", 14f, UiKit.col(ctx, R.color.text));
        transcriptText.setTextIsSelectable(true);
        root.addView(transcriptText, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 12, ctx));

        replyLabel = UiKit.tv(ctx, "J.A.R.V.I.S.", 11f, UiKit.col(ctx, R.color.cyan));
        replyLabel.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(replyLabel, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 4, ctx));
        replyText = UiKit.tv(ctx, "Standing by, sir.", 14.5f, UiKit.col(ctx, R.color.text));
        replyText.setTextIsSelectable(true);
        root.addView(replyText, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 6, ctx));

        metaText = UiKit.tv(ctx, "Local Hex STT · British TTS", 11f, UiKit.col(ctx, R.color.muted));
        root.addView(metaText, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 0, ctx));
    }

    public View getView() {
        return scroll;
    }

    public McuHudView getOrb() {
        return orb;
    }

    public void setRecording(boolean recording) {
        micButton.setText(recording ? "STOP RECORDING" : "TAP TO SPEAK");
        micButton.setBackgroundColor(recording ? UiKit.col(ctx, R.color.err) : android.graphics.Color.rgb(0, 48, 58));
        micButton.setTextColor(recording ? UiKit.col(ctx, R.color.text) : UiKit.col(ctx, R.color.cyan_soft));
        dictateButton.setEnabled(!recording);
    }

    public void setDictating(boolean dictating) {
        dictateButton.setText(dictating ? "Dictate ON" : "Dictate");
        dictateButton.setBackgroundColor(dictating ? android.graphics.Color.rgb(0, 50, 61) : UiKit.col(ctx, R.color.panel_alt));
    }

    public void setStatus(String s, String mode) {
        statusText.setText(s);
        orb.setState(mode);
    }

    public void setLevel(float level) {
        orb.setLevel(level);
    }

    public void setTranscript(String s) {
        transcriptText.setText(s == null || s.length() == 0 ? "Awaiting input…" : s);
    }

    public void setReply(String s, String meta) {
        if (s == null || s.length() == 0) {
            replyText.setText("Standing by, sir.");
        } else {
            replyText.setText(MarkdownLite.render(s, UiKit.col(ctx, R.color.text), UiKit.col(ctx, R.color.cyan_soft)));
        }
        metaText.setText(meta == null ? "Local Hex STT · British TTS" : meta);
    }
}
