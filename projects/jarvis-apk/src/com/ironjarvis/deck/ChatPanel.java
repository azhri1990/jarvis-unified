package com.ironjarvis.deck;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Native chat tab backed by /api/chat (text and synced voice turns). */
public final class ChatPanel {
    public interface Callback {
        void onChatSend(String agent, String text);
        void onChatStop();
        void onChatMic();
        void onChatRefreshHistory();
    }

    private static final int MAX_BUBBLES = 80;

    private final Context ctx;
    private final Callback cb;
    private final LinearLayout root;
    private final TextView agentPill;
    private final TextView statusLine;
    private final LinearLayout messages;
    private final ScrollView scroll;
    private final EditText input;
    private final Button sendBtn;
    private final Button stopBtn;
    private Button modeBtn;
    private TextView streamBody;
    private TextView streamMeta;
    private String agent = "jarvis";
    private static final String[] MODES = {"chat", "plan", "debug", "review", "analyze", "tactical"};
    private int modeIdx = 0;

    public ChatPanel(Context ctx, Callback cb) {
        this.ctx = ctx;
        this.cb = cb;

        root = UiKit.col(ctx);
        root.setBackgroundColor(UiKit.col(ctx, R.color.bg_deep));
        root.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));

        LinearLayout top = UiKit.row(ctx);
        TextView title = UiKit.tv(ctx, "J.A.R.V.I.S. UNIFIED CORE", 15.5f, UiKit.col(ctx, R.color.cyan_soft));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        agentPill = UiKit.pill(ctx, "UNIFIED", UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.cyan));
        agentPill.setTextSize(10.5f);
        agentPill.setOnClickListener(v -> cycleMode());
        top.addView(agentPill);

        Button histBtn = UiKit.btn(ctx, "Sync", UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.cyan), UiKit.col(ctx, R.color.stroke));
        histBtn.setMinimumHeight(UiKit.dp(ctx, 32));
        histBtn.setTextSize(11f);
        histBtn.setOnClickListener(v -> cb.onChatRefreshHistory());
        LinearLayout.LayoutParams histLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        histLp.setMargins(UiKit.dp(ctx, 8), 0, 0, 0);
        top.addView(histBtn, histLp);

        modeBtn = UiKit.btn(ctx, "CHAT", UiKit.col(ctx, R.color.mcu_panel), UiKit.col(ctx, R.color.cyan), UiKit.col(ctx, R.color.mcu_edge));
        modeBtn.setMinimumHeight(UiKit.dp(ctx, 32));
        modeBtn.setTextSize(11f);
        modeBtn.setOnClickListener(v -> cycleMode());
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modeLp.setMargins(UiKit.dp(ctx, 6), 0, 0, 0);
        top.addView(modeBtn, modeLp);
        root.addView(top);

        HorizontalScrollView chipsScroll = new HorizontalScrollView(ctx);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = UiKit.row(ctx);
        String[][] quick = {
            {"Status report", "Give me a concise status report of the stack and services."},
            {"Self-heal", "Run a self-heal summary and explain any degraded services."},
            {"Rebuild map", "Summarize REBUILD-MAP for the current stack."},
            {"OmniRoute", "Check OmniRoute status and what recovery command applies."},
            {"Briefing", "Brief me on what JARVIS, TACTICAL CORE, Hex, and OpenCode are doing."},
            {"Plan", "Break this task into a clear step-by-step plan and tell me the first action."},
            {"Recall", "recall"}
        };
        for (String[] q : quick) {
            Button chip = UiKit.btn(ctx, q[0], UiKit.col(ctx, R.color.panel), UiKit.col(ctx, R.color.cyan_soft), UiKit.col(ctx, R.color.stroke));
            chip.setMinimumHeight(UiKit.dp(ctx, 32));
            chip.setTextSize(12f);
            chip.setOnClickListener(v -> cb.onChatSend(agent, q[1]));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, UiKit.dp(ctx, 6), 0);
            chips.addView(chip, clp);
        }
        chipsScroll.addView(chips);
        root.addView(chipsScroll, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 6, ctx));

        statusLine = UiKit.tv(ctx, "Loopback bridge ready · Hex + OmniRoute", 11.5f, UiKit.col(ctx, R.color.muted));
        statusLine.setPadding(UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 4), UiKit.dp(ctx, 4));
        root.addView(statusLine);

        scroll = new ScrollView(ctx);
        messages = UiKit.col(ctx);
        messages.setPadding(0, UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 4));
        scroll.addView(messages);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout inputRow = UiKit.row(ctx);
        inputRow.setGravity(Gravity.BOTTOM);
        input = new EditText(ctx);
        input.setHint("Message JARVIS…");
        input.setHintTextColor(UiKit.col(ctx, R.color.muted));
        input.setTextColor(UiKit.col(ctx, R.color.text));
        input.setTextSize(14.5f);
        input.setMaxLines(4);
        input.setMinLines(1);
        input.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
        input.setBackground(UiKit.bg(ctx, UiKit.col(ctx, R.color.panel), UiKit.col(ctx, R.color.stroke), 10));
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendCurrent();
                return true;
            }
            return false;
        });

        Button micBtn = UiKit.btn(ctx, "Mic", UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.cyan), UiKit.col(ctx, R.color.stroke));
        micBtn.setOnClickListener(v -> cb.onChatMic());

        stopBtn = UiKit.btn(ctx, "■ STOP", android.graphics.Color.rgb(60, 12, 22), UiKit.col(ctx, R.color.err), UiKit.col(ctx, R.color.err));
        stopBtn.setVisibility(View.GONE);
        stopBtn.setOnClickListener(v -> cb.onChatStop());

        sendBtn = UiKit.btn(ctx, "Send", android.graphics.Color.rgb(0, 50, 61), UiKit.col(ctx, R.color.cyan_soft), UiKit.col(ctx, R.color.cyan));
        sendBtn.setOnClickListener(v -> sendCurrent());

        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inputRow.addView(input, inLp);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 56), UiKit.dp(ctx, 46));
        btnLp.setMargins(UiKit.dp(ctx, 6), 0, 0, 0);
        inputRow.addView(micBtn, btnLp);
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 64), UiKit.dp(ctx, 46));
        stopLp.setMargins(UiKit.dp(ctx, 6), 0, 0, 0);
        inputRow.addView(stopBtn, stopLp);
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 64), UiKit.dp(ctx, 46));
        sendLp.setMargins(UiKit.dp(ctx, 6), 0, 0, 0);
        inputRow.addView(sendBtn, sendLp);
        root.addView(inputRow, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0, ctx));
    }

    public View getView() {
        return root;
    }

    public String getAgent() {
        return "jarvis"; // unified core; TACTICAL CORE is a tactical register, not a separate agent
    }

    public String getMode() {
        return MODES[modeIdx];
    }

    public void setAgent(String register) {
        // Compatibility: "tactical" selects the tactical register of the unified core.
        if ("tactical".equalsIgnoreCase(register)) {
            modeIdx = MODES.length - 1;
        } else {
            modeIdx = 0;
        }
        cycleMode();
    }

    private void cycleMode() {
        modeIdx = (modeIdx + 1) % MODES.length;
        String mode = MODES[modeIdx];
        modeBtn.setText(mode.toUpperCase());
        boolean tactical = "tactical".equals(mode);
        agentPill.setText(tactical ? "TACTICAL CORE" : "JARVIS");
        agentPill.setTextColor(tactical ? UiKit.col(ctx, R.color.mcu_red) : UiKit.col(ctx, R.color.cyan));
        UiKit.toast(ctx, tactical ? "TACTICAL CORE · defensive register" : "JARVIS composed · " + mode);
    }

    public void focusInput() {
        input.requestFocus();
    }

    public String getInputText() {
        return input.getText() == null ? "" : input.getText().toString();
    }

    public void setInputText(String s) {
        input.setText(s == null ? "" : s);
        input.setSelection(input.getText().length());
    }

    private void sendCurrent() {
        String text = getInputText().trim();
        if (text.length() == 0) return;
        input.setText("");
        cb.onChatSend(agent, text);
    }

    public void setSending(boolean sending, String label) {
        sendBtn.setEnabled(!sending);
        sendBtn.setAlpha(sending ? 0.55f : 1f);
        stopBtn.setVisibility(sending ? View.VISIBLE : View.GONE);
        statusLine.setText(sending ? label : "Loopback bridge ready · Hex + OmniRoute");
        statusLine.setTextColor(sending ? UiKit.col(ctx, R.color.gold) : UiKit.col(ctx, R.color.muted));
    }

    public void appendMessage(String role, String content, String meta) {
        bubble(role, content, meta);
    }

    private final StringBuilder streamAcc = new StringBuilder();

    public void beginStream() {
        streamAcc.setLength(0);
        LinearLayout wrap = bubble("assistant", "", "STREAMING…");
        streamBody = (TextView) wrap.getChildAt(0);
        streamMeta = (TextView) wrap.getChildAt(1);
    }

    public void appendStreamDelta(String delta) {
        if (delta == null || delta.length() == 0) return;
        streamAcc.append(delta);
        if (streamBody != null) {
            streamBody.setText(streamAcc.toString());
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    public String finishStream(String meta, boolean stopped) {
        if (streamBody != null) {
            streamBody.setText(MarkdownLite.render(streamAcc.toString(),
                UiKit.col(ctx, R.color.text), UiKit.col(ctx, R.color.cyan_soft)));
        }
        if (stopped) streamAcc.append(" [STOPPED]");
        if (streamMeta != null) streamMeta.setText(meta);
        return streamAcc.toString();
    }

    private LinearLayout bubble(String role, String content, String meta) {
        LinearLayout wrap = UiKit.col(ctx);
        boolean isUser = "user".equals(role);
        wrap.setGravity(isUser ? Gravity.END : Gravity.START);

        TextView bubble = UiKit.tv(ctx, "", 14f, UiKit.col(ctx, R.color.text));
        if (isUser) {
            bubble.setText(content == null ? "" : content);
            bubble.setBackground(UiKit.bg(ctx, android.graphics.Color.rgb(18, 40, 62), UiKit.col(ctx, R.color.cyan), 12));
        } else if ("system".equals(role)) {
            bubble.setText(MarkdownLite.render(content, UiKit.col(ctx, R.color.muted), UiKit.col(ctx, R.color.gold)));
            bubble.setTextColor(UiKit.col(ctx, R.color.muted));
            bubble.setBackground(UiKit.bg(ctx, UiKit.col(ctx, R.color.bg_bar), UiKit.col(ctx, R.color.stroke), 10));
        } else {
            bubble.setText(MarkdownLite.render(content, UiKit.col(ctx, R.color.text), UiKit.col(ctx, R.color.cyan_soft)));
            bubble.setBackground(UiKit.bg(ctx, UiKit.col(ctx, R.color.panel), UiKit.col(ctx, R.color.stroke), 12));
        }
        bubble.setTextIsSelectable(true);
        bubble.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 9), UiKit.dp(ctx, 12), UiKit.dp(ctx, 9));
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        int maxW = (int) (screenW * 0.84);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.width = Math.min(blp.width, maxW);
        wrap.addView(bubble, blp);

        if (meta != null && meta.length() > 0) {
            TextView m = UiKit.tv(ctx, meta, 10.5f, UiKit.col(ctx, R.color.muted));
            m.setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 3), UiKit.dp(ctx, 6), 0);
            wrap.addView(m);
        }

        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.setMargins(0, UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 4));
        messages.addView(wrap, wlp);
        while (messages.getChildCount() > MAX_BUBBLES) {
            messages.removeViewAt(0);
        }
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        return wrap;
    }

    public void loadHistory(JSONArray arr) {
        messages.removeAllViews();
        if (arr == null || arr.length() == 0) {
            appendMessage("assistant", "At your service, sir. Ask me anything or tap the Mic for a voice turn.", "local HUD");
            return;
        }
        int start = Math.max(0, arr.length() - 40);
        for (int i = start; i < arr.length(); i++) {
            JSONObject m = arr.optJSONObject(i);
            if (m == null) continue;
            String role = m.optString("role", "assistant");
            String content = m.optString("content", "");
            String src = m.optString("source", "");
            String meta = (m.optString("agent", "")) + (src.length() > 0 ? " · " + src : "");
            appendMessage(role, content, meta.trim());
        }
    }
}
