package com.ironjarvis.deck;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity implements
        JarvisBridge.Host,
        HudWebView.Callbacks,
        ChatPanel.Callback,
        VoicePanel.Callback,
        SystemPanel.Callback,
        VoiceRecorder.Listener,
        TtsEngine.Listener,
        JarvisFsm.Listener {

    // Deck and HUD are fused into one canonical WebView surface (persistent, non-reloading).
    private static final int TAB_DECK = 0, TAB_CHAT = 1, TAB_VOICE = 2, TAB_SYSTEM = 3;
    private static final String[] TAB_NAMES = {"Deck", "Chat", "Voice", "System"};
    private static final int REQ_MIC_PERMISSION = 2001;
    private static final int REQ_FILE_CHOOSER = 2002;
    private static final String START_CMD = "cd /workspace/iron-jarvis && ./bin/iron-jarvis start";
    private static final String CHANNEL_ID = "jarvis_deck";

    private Prefs prefs;
    private JarvisFsm fsm;
    private int batteryPct = -1;
    private long lastInteractionMs = System.currentTimeMillis();
    private int statusTick = 0;
    private int healthTick = 0;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "jarvis-io");
        t.setDaemon(true);
        return t;
    });
    private ScheduledExecutorService poller;

    private LinearLayout rootView;
    private LinearLayout headerBar;
    private LinearLayout navBar;
    private FrameLayout contentPane;
    private boolean deckChromeVisible = false;
    private TextView headerUrl;
    private TextView headerStatus;
    private final Button[] navButtons = new Button[4];
    private final View[] tabViews = new View[4];
    private ChatPanel chatPanel;
    private VoicePanel voicePanel;
    private SystemPanel systemPanel;
    private DeviceReport deviceReport;
    private TextView beacon;
    private LinearLayout dock;
    private boolean focusMode = false;
    private HudWebView hud;
    private TtsEngine tts;
    private VoiceRecorder recorder;
    private ValueCallback<Uri[]> fileChooserCallback;
    private Runnable pendingMicRunnable;
    private long speakPulseStarted = 0L;
    private final Runnable speakPulse = new Runnable() {
        @Override
        public void run() {
            if (speakPulseStarted == 0L) return;
            double t = (System.currentTimeMillis() - speakPulseStarted) / 120.0;
            float lv = (float) (0.22 + 0.22 * Math.abs(Math.sin(t)));
            if (voicePanel != null) voicePanel.setLevel(lv);
            ui.postDelayed(this, 90L);
        }
    };

    private int currentTab = TAB_DECK;
    private final AtomicBoolean chatBusy = new AtomicBoolean(false);
    private final AtomicBoolean dictateMode = new AtomicBoolean(false);
    private volatile JSONObject lastHealth;
    private volatile JSONObject lastStatus;
    private volatile long lastLatency = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        try {
            BatteryManager bm = (BatteryManager) getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) batteryPct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        } catch (Exception ignored) {
        }
        fsm = new JarvisFsm(this);
        deviceReport = new DeviceReport(this);
        recorder = new VoiceRecorder();
        tts = new TtsEngine(this, this);
        tts.setLanguage(prefs.ttsLanguage());

        LinearLayout root = UiKit.col(this);
        root.setBackgroundColor(UiKit.col(this, R.color.bg_deep));

        LinearLayout header = UiKit.row(this);
        headerBar = header;
        header.setBackgroundColor(UiKit.col(this, R.color.bg_bar));
        header.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
        LinearLayout headCol = UiKit.col(this);
        TextView appName = UiKit.tv(this, "J.A.R.V.I.S. // MARK VII", 14.5f, UiKit.col(this, R.color.mcu_holo));
        appName.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        headerUrl = UiKit.tv(this, prefs.url(), 10.5f, UiKit.col(this, R.color.muted));
        headerUrl.setSingleLine(true);
        headCol.addView(appName);
        headCol.addView(headerUrl);
        header.addView(headCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerStatus = UiKit.pill(this, "CHECKING", UiKit.col(this, R.color.panel), UiKit.col(this, R.color.muted));
        header.addView(headerStatus);
        root.addView(header);

        FrameLayout content = new FrameLayout(this);
        content.setBackgroundColor(UiKit.col(this, R.color.bg_deep));
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rootView = root;
        contentPane = content;

        LinearLayout nav = UiKit.row(this);
        navBar = nav;
        nav.setBackgroundColor(UiKit.col(this, R.color.bg_bar));
        nav.setPadding(UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 4));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            boolean micFab = (i == TAB_VOICE);
            Button b = UiKit.btn(this, micFab ? "◉" : TAB_NAMES[i],
                micFab ? UiKit.col(this, R.color.mcu_holo) : UiKit.col(this, R.color.bg_bar),
                micFab ? UiKit.col(this, R.color.bg_deep) : UiKit.col(this, R.color.muted),
                micFab ? UiKit.col(this, R.color.mcu_reactor) : 0);
            b.setTextSize(micFab ? 20f : 11.5f);
            b.setMinimumHeight(UiKit.dp(this, micFab ? 50 : 46));
            b.setOnClickListener(v -> selectTab(idx));
            navButtons[i] = b;
            LinearLayout.LayoutParams lp = UiKit.weightLp(1f, this, 2);
            if (micFab) {
                lp.width = UiKit.dp(this, 54);
                lp.height = UiKit.dp(this, 54);
                lp.weight = 0f;
                lp.topMargin = -UiKit.dp(this, 16);
                b.setBackground(UiKit.bg(this, UiKit.col(this, R.color.mcu_holo),
                    UiKit.col(this, R.color.mcu_reactor), 27));
            }
            nav.addView(b, lp);
        }
        root.addView(nav);
        setContentView(root);
        buildFocusOverlay();

        applyKeepAwake(prefs.keepAwake());
        selectTab(TAB_DECK);
        setFocusMode(prefs.focusMode(), false);
        fsm.dispatch(JarvisFsm.Event.BOOT_OK, "J.A.R.V.I.S. UNIFIED CORE v" + VersionInfo.VERSION_NAME + " · device telemetry");
        handleIntent(getIntent());
        refreshHealth();
        refreshWeather();
    }

    @Override
    protected void onResume() {
        super.onResume();
        startPolling();
        if (hud != null) hud.onResumeWebView();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopPolling();
        if (hud != null) hud.onPauseWebView();
        if (recorder.isRecording()) recorder.cancel();
        speakPulseStarted = 0L;
        ui.removeCallbacks(speakPulse);
    }

    @Override
    protected void onDestroy() {
        stopPolling();
        speakPulseStarted = 0L;
        ui.removeCallbacks(speakPulse);
        recorder.release();
        tts.shutdown();
        if (hud != null) hud.destroy();
        io.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (currentTab != TAB_DECK) {
            selectTab(TAB_DECK);
            return;
        }
        if (hud != null && hud.goBack()) return;
        super.onBackPressed();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER && fileChooserCallback != null) {
            ValueCallback<Uri[]> cb = fileChooserCallback;
            fileChooserCallback = null;
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                String dataString = data.getDataString();
                if (dataString != null) {
                    results = new Uri[]{Uri.parse(dataString)};
                } else {
                    ClipData clip = data.getClipData();
                    if (clip != null && clip.getItemCount() > 0) {
                        results = new Uri[clip.getItemCount()];
                        for (int i = 0; i < clip.getItemCount(); i++) {
                            results[i] = clip.getItemAt(i).getUri();
                        }
                    }
                }
            }
            cb.onReceiveValue(results);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC_PERMISSION && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            Runnable r = pendingMicRunnable;
            pendingMicRunnable = null;
            if (r != null) r.run();
        } else if (requestCode == REQ_MIC_PERMISSION) {
            pendingMicRunnable = null;
            voicePanel().setStatus("Microphone permission denied", "error");
            fsm.dispatch(JarvisFsm.Event.FAULT, "RECORD_AUDIO denied");
            UiKit.toast(this, "RECORD_AUDIO permission denied");
        }
    }

    // ---- Tab management ----

    /** Hide native chrome on the fused Deck/HUD tab so the HUD fills the homescreen. */
    private void setDeckChrome(boolean visible) {
        deckChromeVisible = visible;
        if (headerBar != null) headerBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (navBar != null) navBar.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onTabRequest(String tab) {
        if ("chat".equalsIgnoreCase(tab)) selectTab(TAB_CHAT);
        else if ("voice".equalsIgnoreCase(tab) || "mic".equalsIgnoreCase(tab)) selectTab(TAB_VOICE);
        else if ("system".equalsIgnoreCase(tab) || "selfheal".equalsIgnoreCase(tab)) selectTab(TAB_SYSTEM);
        else if ("docs".equalsIgnoreCase(tab)) showDocsDialog();
        else if ("settings".equalsIgnoreCase(tab)) showServerDialog();
        else selectTab(TAB_DECK);
    }

    private void selectTab(int idx) {
        currentTab = idx;
        setDeckChrome(idx != TAB_DECK);
        contentPane.removeAllViews();
        View v = tabView(idx);
        contentPane.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            boolean active = i == idx;
            if (i == TAB_VOICE) {
                navButtons[i].setTextColor(UiKit.col(this, R.color.bg_deep));
            } else {
                navButtons[i].setTextColor(active ? UiKit.col(this, R.color.cyan) : UiKit.col(this, R.color.muted));
                navButtons[i].setBackgroundColor(active ? UiKit.col(this, R.color.mcu_panel) : UiKit.col(this, R.color.bg_bar));
            }
        }
        if (idx == TAB_DECK) updatePanels();
        if (idx == TAB_CHAT) syncChatHistory(false);
        if (idx == TAB_SYSTEM) updateSystemPanel();
        if (idx == TAB_DECK) {
            HudWebView h = getHud();
            if (h.getWebView() != null && (h.getWebView().getUrl() == null || h.getWebView().getUrl().length() == 0)) {
                h.loadHome(); // first open only: attached before load, never reloads on tab switches
            } else {
                h.onResumeWebView();
            }
        }
    }

    private View tabView(int idx) {
        if (tabViews[idx] != null) return tabViews[idx];
        View v;
        switch (idx) {
            case TAB_DECK:
                v = getHud().getView(); // merged Deck/HUD surface
                break;
            case TAB_CHAT:
                chatPanel = new ChatPanel(this, this);
                v = chatPanel.getView();
                break;
            case TAB_VOICE:
                voicePanel = new VoicePanel(this, this);
                voicePanel.getOrb().setTheme(prefs.theme());
                voicePanel.getOrb().setFrozen(focusMode);
                v = voicePanel.getView();
                break;
            case TAB_SYSTEM:
                systemPanel = new SystemPanel(this, this);
                v = systemPanel.getView();
                break;
            default:
                v = getHud().getView();
                break;
        }
        tabViews[idx] = v;
        return v;
    }

    private ChatPanel chatPanel() {
        if (chatPanel == null) tabView(TAB_CHAT);
        return chatPanel;
    }

    private VoicePanel voicePanel() {
        if (voicePanel == null) tabView(TAB_VOICE);
        return voicePanel;
    }

    private SystemPanel systemPanel() {
        if (systemPanel == null) tabView(TAB_SYSTEM);
        return systemPanel;
    }

    private HudWebView getHud() {
        if (hud == null) hud = new HudWebView(this, this);
        return hud;
    }

    // ---- In-app Focus / Command Dock (zero system overlay) ----

    private void buildFocusOverlay() {
        beacon = UiKit.tv(this, "◀ JARVIS", 11f, UiKit.col(this, R.color.cyan_soft));
        beacon.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        beacon.setGravity(Gravity.CENTER);
        beacon.setBackgroundColor(android.graphics.Color.rgb(6, 24, 38));
        beacon.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 12), UiKit.dp(this, 4), UiKit.dp(this, 12));
        beacon.setAlpha(0.82f);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(UiKit.dp(this, 34), UiKit.dp(this, 110));
        blp.gravity = Gravity.END | Gravity.TOP;
        blp.topMargin = UiKit.dp(this, 56);
        beacon.setLayoutParams(blp);
        beacon.setOnClickListener(v -> {
            if (dock.getVisibility() == View.VISIBLE) dock.setVisibility(View.GONE);
            else dock.setVisibility(View.VISIBLE);
            vibrate(15);
        });
        contentPane.addView(beacon, blp);

        dock = UiKit.col(this);
        dock.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 8), UiKit.dp(this, 8), UiKit.dp(this, 8));
        dock.setBackground(UiKit.bg(this, android.graphics.Color.rgb(8, 21, 34),
            UiKit.col(this, R.color.mcu_edge), 10));
        String[][] actions = {
            {"Speak", "focus-speak"}, {"Self-heal", "focus-heal"},
            {"Reconnect", "focus-reconnect"}, {"Metrics", "focus-metrics"},
            {"Exit focus", "focus-exit"}
        };
        for (String[] a : actions) {
            Button b = UiKit.btn(this, a[0], UiKit.col(this, R.color.mcu_panel),
                UiKit.col(this, R.color.cyan_soft), UiKit.col(this, R.color.mcu_edge));
            b.setMinimumHeight(UiKit.dp(this, 38));
            b.setTextSize(12f);
            final String act = a[1];
            b.setOnClickListener(v -> {
                dock.setVisibility(View.GONE);
                onFocusAction(act);
            });
            dock.addView(b, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, 0, 0, 4, this));
        }
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(UiKit.dp(this, 122),
            ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        dlp.rightMargin = UiKit.dp(this, 4);
        dock.setLayoutParams(dlp);
        dock.setVisibility(View.GONE);
        contentPane.addView(dock, dlp);
    }

    private void onFocusAction(String action) {
        switch (action) {
            case "focus-speak":
                setFocusMode(false, false);
                selectTab(TAB_VOICE);
                toggleMic();
                break;
            case "focus-heal": runSelfHeal(); break;
            case "focus-reconnect": refreshHealth(); refreshStatus(); break;
            case "focus-metrics": showTextDialog("Device metrics", deviceReport.toJson(
                appVersion(), fsm.isOnline(), lastLatency, fsm.state().name(), focusMode,
                orbFps(), true, tts.isReady())); break;
            case "focus-exit": setFocusMode(false, true); break;
            default: break;
        }
    }

    private float orbFps() {
        float a = 0f; // Deck HUD orb renders inside the persistent WebView
        float b = voicePanel != null ? voicePanel.getOrb().getFps() : 0f;
        return Math.max(a, b);
    }

    private void setFocusMode(boolean on, boolean toast) {
        focusMode = on;
        prefs.setFocusMode(on);
        prefs.setKeepAwake(on);
        applyKeepAwake(on);
        if (beacon != null) beacon.setVisibility(on ? View.VISIBLE : View.GONE);
        if (dock != null) dock.setVisibility(View.GONE);
        if (hud != null) hud.applyFocus(on);
        if (voicePanel != null) voicePanel.getOrb().setFrozen(on);
        tts.stop();
        startPolling();
        fsm.dispatch(on ? JarvisFsm.Event.TTS_DONE
                : (fsm.isOnline() ? JarvisFsm.Event.SERVER_ONLINE : JarvisFsm.Event.SERVER_OFFLINE),
            on ? "Focus mode · minimal polling · 0% orb animation" : "Focus mode off");
        if (toast) UiKit.toast(this, on ? "Focus mode ON · tap Edge Beacon for Command Dock"
                                       : "Focus mode OFF");
    }

    // ---- MCU polling, watchdog & state ----

    private void startPolling() {
        stopPolling();
        poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "jarvis-poller");
            t.setDaemon(true);
            return t;
        });
        poller.scheduleWithFixedDelay(() -> deviceReport.sampleCpu(), 0, 2, TimeUnit.SECONDS);
        if (focusMode) {
            poller.scheduleWithFixedDelay(this::refreshHealth, 3, 60, TimeUnit.SECONDS);
        } else {
            poller.scheduleWithFixedDelay(this::refreshStatus, 0, 5, TimeUnit.SECONDS);
            poller.scheduleWithFixedDelay(this::refreshHealth, 3, 15, TimeUnit.SECONDS);
            poller.scheduleWithFixedDelay(() -> fsm.checkWatchdog(), 1, 2, TimeUnit.SECONDS);
        }
        poller.scheduleWithFixedDelay(this::refreshWeather, 5, 600, TimeUnit.SECONDS);
    }

    private void refreshWeather() {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/weather", 6000);
            if (!r.ok()) return;
            try {
                final JSONObject w = new JSONObject(r.body);
                // Weather card is rendered by the merged Deck/HUD WebView.
            } catch (Exception ignored) {
            }
        });
    }

    private void stopPolling() {
        if (poller != null) {
            poller.shutdownNow();
            poller = null;
        }
    }

    private boolean idleBackoff(int tick) {
        // After 60s without interaction, halve/third poll frequency to save battery.
        return System.currentTimeMillis() - lastInteractionMs > 60000L && (tick % 3 != 0);
    }

    private void refreshStatus() {
        if (idleBackoff(++statusTick)) return;
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/status", 4000);
            if (r.ok()) {
                try {
                    lastStatus = new JSONObject(r.body);
                    ui.post(this::updatePanels);
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void refreshHealth() {
        if (idleBackoff(++healthTick)) return;
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/health", 6000);
            boolean ok = r.ok();
            JSONObject parsed = null;
            if (ok) {
                try {
                    parsed = new JSONObject(r.body);
                    if (parsed.has("ok") && !parsed.optBoolean("ok")) ok = false;
                } catch (Exception e) {
                    ok = false;
                }
            }
            final JSONObject health = ok ? parsed : null;
            final boolean isOk = ok;
            final long ms = r.ms;
            final String summary = r.summary();
            ui.post(() -> {
                lastLatency = ms;
                if (health != null) {
                    lastHealth = health;
                    prefs.saveHealthJson(health.toString());
                }
                prefs.recordHealth(isOk, summary, ms);
                fsm.heartbeat(isOk, ms, isOk ? "loopback nominal · " + ms + "ms" : "server unreachable · " + summary);
                if (hud != null && hud.getWebView() != null && hud.getWebView().getUrl() == null) {
                    hud.loadHome();
                }
            });
        });
    }

    @Override
    public void onState(JarvisFsm.Snapshot s) {
        final boolean up = s.online;
        int color = s.state == JarvisFsm.State.FAULT ? UiKit.col(this, R.color.mcu_red)
            : s.state == JarvisFsm.State.OFFLINE ? UiKit.col(this, R.color.mcu_gold)
            : s.state == JarvisFsm.State.IDLE ? UiKit.col(this, R.color.ok)
            : UiKit.col(this, R.color.cyan);
        headerStatus.setText(s.state.name() + (up ? " · " + lastLatency + "ms" : " · OFFLINE"));
        headerStatus.setTextColor(color);
        headerUrl.setText(prefs.url() + (up ? "" : " (unreachable)"));
        if (voicePanel != null) {
            if (!recorder.isRecording()) {
                voicePanel.setStatus(s.detail.length() > 0 ? s.detail : "Ready · tap to speak", s.mode());
            }
            voicePanel.getOrb().setPower(batteryPct);
        }
        updatePanels();
    }

    @Override
    public void onFault(String reason) {
        vibrate(45);
        UiKit.toast(this, "MCU fault: " + reason);
    }

    private void updatePanels() {
        JarvisFsm.Snapshot s = fsm.snapshot();
        // Deck/HUD surface is owned by HudWebView; header + FSM state stay canonical here.
        if (systemPanel != null) updateSystemPanel();
    }

    private void updateSystemPanel() {
        if (systemPanel == null) return;
        JarvisFsm.Snapshot s = fsm.snapshot();
        String diag = "server=" + prefs.url() + "\nstate=" + s.state + " · online=" + s.online
                + " · latency=" + lastLatency + "ms"
                + "\ncore=" + s.detail
                + "\ntts=" + tts.getVoiceSummary()
                + "\nmic=" + (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ? "granted" : "denied")
                + "\nversion=" + appVersion();
        String mcu = fsm.telemetry().toJson(appVersion()) + "\n-- trace --\n" + s.trace;
        systemPanel.update(diag, prefs.savedServersJson(), prefs.lastHealthJson(), mcu,
            prefs.theme(), deviceReport.summary(orbFps()), focusMode);
    }

    @Override
    public String mcuTheme() {
        return prefs.theme();
    }

    private void applyMcuTheme() {
        String t = prefs.theme();
        if (voicePanel != null) voicePanel.getOrb().setTheme(t);
        if (hud != null) hud.applyTheme();
        updateSystemPanel();
        UiKit.toast(this, "HUD theme: " + t.toUpperCase());
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        lastInteractionMs = System.currentTimeMillis();
        return super.dispatchTouchEvent(ev);
    }

    // ---- Panels callbacks ----

    @Override
    public void onChatSend(String agent, String text) {
        sendChat(agent, text);
    }

    @Override
    public void onChatStop() {
        io.execute(() -> HttpApi.postJson(prefs.url(), "api/stop", "{}", 4000));
        tts.stop();
        fsm.dispatch(JarvisFsm.Event.TTS_DONE, "stream stopped by user");
        UiKit.toast(this, "Stopped, sir.");
    }

    @Override
    public void onChatMic() {
        selectTab(TAB_VOICE);
        dictateMode.set(true);
        voicePanel().setDictating(true);
        toggleMic();
    }

    @Override
    public void onChatRefreshHistory() {
        syncChatHistory(true);
    }

    @Override
    public void onSystemAction(String action) {
        switch (action) {
            case "refresh": refreshHealth(); refreshStatus(); fsm.checkWatchdog(); break;
            case "selfheal": runSelfHeal(); break;
            case "mcu-reset": fsm.reset(); UiKit.toast(this, "MCU core reset"); break;
            case "theme": prefs.setTheme(prefs.nextTheme()); applyMcuTheme(); break;
            case "memory": showMemoryDialog(); break;
            case "skills": showSkillForgeDialog(); break;
            case "focus": setFocusMode(!focusMode, true); break;
            case "device-report": showTextDialog("Device report", deviceReport.toJson(
                appVersion(), fsm.isOnline(), lastLatency, fsm.state().name(), focusMode,
                orbFps(), true, tts.isReady())); break;
            case "copy-report": copyText("Device report", deviceReport.toJson(
                appVersion(), fsm.isOnline(), lastLatency, fsm.state().name(), focusMode,
                orbFps(), true, tts.isReady()), true); break;
            case "briefing": fetchTextDialog("Tactical briefing", "api/briefing", 6000); break;
            case "index": showIndexDialog(); break;
            case "cyber": fetchTextDialog("Cyber protection", "api/cyber/scan", 8000); break;
            case "stack-map": fetchTextDialog("Canonical stack map", "api/stack/map", 6000); break;
            case "draft": showDraftForm(); break;
            case "undo": fetchPostDialog("Undo", "api/undo", "{}"); break;
            case "audit": fetchTextDialog("Action audit trail", "api/audit?limit=50", 6000); break;
            case "approvals": showApprovalsDialog(); break;
            case "tasks": showTasksDialog(); break;
            case "fix": fixConnection(); break;
            case "docs": showDocsDialog(); break;
            case "copy-start": copyText("Start command", START_CMD, true); break;
            case "open-termux": openTermuxApp(); break;
            case "settings": showServerDialog(); break;
            case "clear-web":
                if (hud != null) hud.clearWebData();
                UiKit.toast(this, "WebView data cleared");
                break;
            case "clear-servers":
                prefs.clearConnHistory();
                updateSystemPanel();
                UiKit.toast(this, "Connection history cleared");
                break;
            default: break;
        }
    }

    @Override
    public void onVoiceAction(String action) {
        switch (action) {
            case "toggle-mic": toggleMic(); break;
            case "dictate":
                dictateMode.set(!dictateMode.get());
                voicePanel().setDictating(dictateMode.get());
                break;
            case "stop-tts": tts.stop(); break;
            default: break;
        }
    }

    // ---- Chat ----

    private void syncChatHistory(boolean toast) {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/chat", 6000);
            if (!r.ok()) {
                ui.post(() -> {
                    if (toast) UiKit.toast(this, "Could not sync chat history: " + r.summary());
                    return;
                });
                return;
            }
            try {
                JSONObject obj = new JSONObject(r.body);
                JSONArray arr = obj.optJSONArray("messages");
                ui.post(() -> chatPanel().loadHistory(arr));
            } catch (Exception ignored) {
            }
        });
    }

    private void sendChat(String agent, String text) {
        if (text == null || text.trim().length() == 0) return;
        if (!chatBusy.compareAndSet(false, true)) {
            UiKit.toast(this, "Already processing a request");
            return;
        }
        final String msg = text.trim();
        final String ag = agent == null ? "jarvis" : agent;
        fsm.dispatch(JarvisFsm.Event.CHAT_SEND, ag + " · " + msg.substring(0, Math.min(80, msg.length())));
        chatPanel().appendMessage("user", msg, ag);
        chatPanel().setSending(true, "Streaming response… · tap ■ STOP");
        io.execute(() -> {
            JSONObject body = new JSONObject();
            try {
                body.put("message", msg);
                body.put("agent", ag);
                body.put("mode", chatPanel().getMode());
            } catch (Exception ignored) {
            }
            ui.post(chatPanel()::beginStream);
            final String[] runId = {""};
            final String[] source = {"stream"};
            HttpApi.Result r = HttpApi.streamPost(prefs.url(), "api/chat/stream", body.toString(),
                (event, data) -> {
                    try {
                        JSONObject o = new JSONObject(data);
                        if ("meta".equals(event)) {
                            runId[0] = o.optString("run_id", "");
                        } else if ("delta".equals(event)) {
                            final String chunk = o.optString("");
                            ui.post(() -> chatPanel().appendStreamDelta(chunk));
                        } else if ("done".equals(event) || "stopped".equals(event)) {
                            final boolean stopped = "stopped".equals(event);
                            source[0] = o.optString("source", stopped ? "stopped" : "stream");
                            final String meta = ag.toUpperCase() + " · " + source[0] + (stopped ? " · STOPPED" : "");
                            ui.post(() -> {
                                String reply = chatPanel().finishStream(meta, stopped);
                                chatBusy.set(false);
                                chatPanel().setSending(false, "");
                                if (!stopped && prefs.autoSpeak() && prefs.ttsEnabled()) tts.speak(reply, 1.0f);
                                else fsm.dispatch(JarvisFsm.Event.TTS_DONE, "stream complete");
                            });
                        }
                    } catch (Exception ignored) {
                    }
                }, 6000, 60000);
            if (!r.ok()) {
                ui.post(() -> {
                    chatBusy.set(false);
                    chatPanel().setSending(false, "");
                    chatPanel().appendMessage("assistant", "Connection issue: " + r.summary(), "local error");
                });
            }
        });
    }

    // ---- Voice & recorder ----

    private void toggleMic() {
        if (recorder.isRecording()) {
            recorder.stop();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingMicRunnable = this::startMicCapture;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERMISSION);
            return;
        }
        startMicCapture();
    }

    private void startMicCapture() {
        tts.stop(); // self-echo guard: never capture JARVIS's own speech
        fsm.dispatch(JarvisFsm.Event.MIC_START, "self-echo guard · PCM16 16kHz · adaptive VAD");
        voicePanel().setRecording(true);
        voicePanel().setStatus("Listening… auto-stops on silence", "listening");
        vibrate(18);
        recorder.start(this);
    }

    @Override
    public void onRecordingState(boolean recording) {
        voicePanel().setRecording(recording);
    }

    @Override
    public void onAudioLevel(float normalizedLevel) {
        voicePanel().setLevel(normalizedLevel);
    }

    @Override
    public void onAudioCancelled() {
        fsm.dispatch(JarvisFsm.Event.MIC_CANCEL, "capture cancelled");
        voicePanel().setStatus("Recording cancelled", "idle");
        voicePanel().setLevel(0f);
    }

    @Override
    public void onAudioError(String message) {
        fsm.dispatch(JarvisFsm.Event.FAULT, "mic: " + message);
        voicePanel().setStatus("Mic error: " + message, "error");
        voicePanel().setLevel(0f);
        UiKit.toast(this, "Mic error: " + message);
    }

    @Override
    public void onAudioReady(byte[] wav, int sampleRate, long durationMs, boolean autoStopped) {
        voicePanel().setLevel(0f);
        if (wav == null || wav.length < 1024) {
            fsm.dispatch(JarvisFsm.Event.MIC_CANCEL, "capture too short");
            voicePanel().setStatus("Too short — tap to speak again", "idle");
            return;
        }
        final boolean dictate = dictateMode.getAndSet(false);
        voicePanel().setDictating(false);
        fsm.dispatch(JarvisFsm.Event.MIC_AUDIO,
            "WAV " + (wav.length / 1024) + "KB · " + durationMs + "ms" + (autoStopped ? " · VAD stop" : ""));
        voicePanel().setStatus("Transcribing with Hex…", "working");
        final int rate = sampleRate;
        io.execute(() -> {
            String path = dictate ? "api/voice/transcribe" : "api/voice/turn";
            HttpApi.Result r = HttpApi.postAudio(prefs.url(), path, wav, "jarvis-voice.wav", "en", 90000);
            String transcript = "";
            String reply = "";
            String meta = "Hex · " + (wav.length / 1024) + "KB / " + durationMs + "ms";
            boolean ok = r.ok();
            if (ok) {
                try {
                    JSONObject res = new JSONObject(r.body);
                    transcript = res.optString("transcript", res.optString("text", ""));
                    reply = res.optString("reply", "");
                    if (res.optBoolean("no_speech", false)) ok = false;
                    meta += " · " + res.optString("source", "hex")
                            + (res.has("latency_ms") ? " · STT " + res.optInt("latency_ms") + "ms" : "");
                } catch (Exception ignored) {
                    ok = false;
                }
            }
            final boolean finalOk = ok;
            final String finalTranscript = transcript;
            final String finalReply = reply;
            final String finalMeta = meta;
            final String finalStatus = r.summary();
            ui.post(() -> {
                if (!finalOk) {
                    fsm.dispatch(JarvisFsm.Event.STT_FAIL, "voice: " + finalStatus);
                    voicePanel().setStatus("Voice error: " + finalStatus, "error");
                    voicePanel().setTranscript(finalTranscript);
                    return;
                }
                fsm.dispatch(JarvisFsm.Event.STT_DONE,
                    (dictate ? "dictation" : "turn") + " · " + finalTranscript.length() + " chars");
                voicePanel().setStatus("Done · tap to speak again", "idle");
                voicePanel().setTranscript(finalTranscript.length() > 0 ? finalTranscript : "(no speech detected)");
                if (dictate) {
                    chatPanel().setInputText((chatPanel().getInputText() + " " + finalTranscript).trim());
                    selectTab(TAB_CHAT);
                    chatPanel().focusInput();
                    UiKit.toast(this, "Dictation added to chat input");
                    return;
                }
                voicePanel().setReply(finalReply, finalMeta);
                chatPanel().appendMessage("user", finalTranscript, "voice");
                chatPanel().appendMessage("assistant", finalReply, "voice");
                if (prefs.ttsEnabled() && prefs.autoSpeak() && finalReply.length() > 0) {
                    tts.speak(finalReply, 1.0f);
                } else {
                    fsm.dispatch(JarvisFsm.Event.TTS_DONE, "voice turn complete");
                }
            });
        });
    }

    @Override
    public void onTtsSpeaking(boolean speaking) {
        fsm.dispatch(speaking ? JarvisFsm.Event.TTS_START : JarvisFsm.Event.TTS_DONE,
            speaking ? "speaking reply" : "speech complete");
        if (speaking) {
            speakPulseStarted = System.currentTimeMillis();
            ui.removeCallbacks(speakPulse);
            ui.post(speakPulse);
            voicePanel().setStatus("Speaking…", "speaking");
        } else {
            speakPulseStarted = 0L;
            ui.removeCallbacks(speakPulse);
            if (voicePanel != null) voicePanel.setLevel(0f);
        }
        if (!speaking && !recorder.isRecording()) {
            voicePanel().setStatus(fsm.isOnline() ? "Ready · tap to speak" : "Offline · tap to speak",
                fsm.isOnline() ? "idle" : "offline");
        }
    }

    // ---- HudWebView callbacks ----

    @Override
    public String serverBaseUrl() {
        return prefs.url();
    }

    @Override
    public void onDeepLink(Uri uri) {
        handleAgentUri(uri);
    }

    @Override
    public void onOpenExternal(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(i);
        } catch (Exception e) {
            UiKit.toast(this, "Cannot open link");
        }
    }

    @Override
    public boolean onGrantAudioPermission(PermissionRequest request) {
        String[] res = request.getResources();
        if (res == null) return false;
        boolean wantsAudio = false;
        for (String r : res) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) wantsAudio = true;
        }
        return wantsAudio && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public boolean onShowFileChooser(ValueCallback<Uri[]> callback) {
        fileChooserCallback = callback;
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(Intent.createChooser(i, "Choose file"), REQ_FILE_CHOOSER);
            return true;
        } catch (Exception e) {
            fileChooserCallback = null;
            return false;
        }
    }

    @Override
    public void onHudLoadState(boolean loading, String message) {
    }

    @Override
    public void onRenderProcessRecovered() {
        UiKit.toast(this, "HUD WebView recovered");
    }

    @Override
    public JarvisBridge.Host bridgeHost() {
        return this;
    }

    // ---- Deep links ----

    private void handleIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.US);
        if (scheme.equals("agentdeck") || scheme.equals("jarvis") || scheme.equals("mcu")) {
            handleAgentUri(uri);
        }
    }

    private void handleAgentUri(Uri uri) {
        String host = uri.getHost();
        if (host == null || host.length() == 0) {
            String path = uri.getPath();
            if (path != null && path.startsWith("/")) host = path.substring(1).split("/")[0];
        }
        if (host == null) host = "";
        host = host.toLowerCase(Locale.US);
        try {
            switch (host) {
                case "set-server":
                case "settings":
                    showServerDialog();
                    break;
                case "fix-connection":
                    fixConnection();
                    break;
                case "copy-start":
                    copyText("Start command", START_CMD, true);
                    break;
                case "open-termux":
                    openTermuxApp();
                    break;
                case "local-diagnostics":
                    showTextDialog("Local diagnostics", buildDiagnosticsJson());
                    break;
                case "recheck-health":
                    refreshHealth();
                    refreshStatus();
                    UiKit.toast(this, "Rechecking server health…");
                    break;
                case "reload-hud":
                    selectTab(TAB_DECK);
                    getHud().reloadHome();
                    break;
                case "local-help":
                    showTextDialog("Local help", buildLocalHelp());
                    break;
                case "copy-diagnostics":
                    copyText("Diagnostics", buildDiagnosticsJson(), true);
                    break;
                case "share-diagnostics":
                    shareText("JARVIS diagnostics", buildDiagnosticsJson());
                    break;
                case "selfheal-last":
                    showLastSelfHeal();
                    break;
                case "quick-actions":
                    showQuickActions();
                    break;
                case "deck":
                    selectTab(TAB_DECK);
                    break;
                case "chat":
                    selectTab(TAB_CHAT);
                    break;
                case "voice":
                    selectTab(TAB_VOICE);
                    break;
                case "hud":
                case "home":
                case "":
                    selectTab(TAB_DECK);
                    break;
                case "system":
                    selectTab(TAB_SYSTEM);
                    break;
                case "reset":
                case "mcu-reset":
                    fsm.reset();
                    UiKit.toast(this, "MCU core reset");
                    break;
                case "state":
                    JarvisFsm.Snapshot s = fsm.snapshot();
                    showTextDialog("MCU state", s.state + " · " + s.detail + "\n" + s.trace);
                    break;
                case "diag":
                case "telemetry":
                    showTextDialog("MCU telemetry", fsm.telemetry().toJson(appVersion()) + "\n-- trace --\n" + fsm.snapshot().trace);
                    break;
                case "theme":
                    prefs.setTheme(prefs.nextTheme());
                    applyMcuTheme();
                    break;
                case "memory":
                case "recall":
                    if ("recall".equals(host)) sendChat("jarvis", "recall");
                    else showMemoryDialog();
                    break;
                case "skills":
                case "skill-forge":
                    showSkillForgeDialog();
                    break;
                case "focus":
                    setFocusMode(!focusMode, true);
                    break;
                case "report":
                case "device-report":
                    showTextDialog("Device report", deviceReport.toJson(
                        appVersion(), fsm.isOnline(), lastLatency, fsm.state().name(), focusMode,
                        orbFps(), true, tts.isReady()));
                    break;
                case "briefing": fetchTextDialog("Tactical briefing", "api/briefing", 6000); break;
                case "index": showIndexDialog(uri.getQueryParameter("q") == null ? "" : uri.getQueryParameter("q")); break;
                case "cyber": fetchTextDialog("Cyber protection", "api/cyber/scan", 8000); break;
                case "map": fetchTextDialog("Canonical stack map", "api/stack/map", 6000); break;
                case "draft": showDraftForm(); break;
                case "stop": onChatStop(); break;
                case "undo": fetchPostDialog("Undo", "api/undo", "{}"); break;
                case "audit": fetchTextDialog("Action audit trail", "api/audit?limit=50", 6000); break;
                case "approvals": showApprovalsDialog(); break;
                case "tasks": showTasksDialog(); break;
                case "language": cycleLanguage(); break;
                case "memories": fetchTextDialog("Memory core", "api/memory", 6000); break;
                case "speak":
                    tts.speak(uri.getQueryParameter("text"), 1.0f);
                    break;
                default:
                    selectTab(TAB_DECK);
                    break;
            }
        } catch (Exception e) {
            UiKit.toast(this, "Deep link error: " + e.getMessage());
        }
    }

    // ---- Dialogs & actions ----

    private void showServerDialog() {
        LinearLayout form = UiKit.col(this);
        form.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 8), UiKit.dp(this, 18), UiKit.dp(this, 8));
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(prefs.url());
        input.setSingleLine(true);
        input.setHint("http://127.0.0.1:8099/");
        form.addView(input);
        TextView hint = UiKit.tv(this, "Local: http://127.0.0.1:8099/ · LAN: http://<phone-ip>:8099/", 11f, UiKit.col(this, R.color.muted));
        hint.setPadding(0, UiKit.dp(this, 6), 0, 0);
        form.addView(hint);
        new AlertDialog.Builder(this)
                .setTitle("Server URL")
                .setView(form)
                .setPositiveButton("Save", (d, w) -> {
                    String url = input.getText().toString().trim();
                    if (url.length() == 0) url = Prefs.DEFAULT_URL;
                    prefs.setUrl(url);
                    updatePanels();
                    if (hud != null) hud.loadHome();
                    refreshHealth();
                })
                .setNeutralButton("Presets", (d, w) -> showPresetsDialog())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showPresetsDialog() {
        List<String> urls = new ArrayList<>();
        for (String u : Prefs.PRESET_URLS) if (!urls.contains(u)) urls.add(u);
        try {
            JSONArray saved = new JSONArray(prefs.savedServersJson());
            for (int i = 0; i < saved.length(); i++) {
                String u = saved.optString(i, "");
                if (u.length() > 0 && !urls.contains(u)) urls.add(u);
            }
        } catch (Exception ignored) {
        }
        String[] items = urls.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("Server presets")
                .setItems(items, (d, which) -> {
                    prefs.setUrl(items[which]);
                    updatePanels();
                    if (hud != null) hud.loadHome();
                    refreshHealth();
                })
                .show();
    }

    private void showDocsDialog() {
        String[] docs = {"README", "REBUILD-MAP", "architecture", "CHANGELOG", "device-map",
            "gap-analysis", "tactical-research", "harness2", "api-research"};
        new AlertDialog.Builder(this)
                .setTitle("Stack docs")
                .setItems(docs, (d, which) -> fetchDoc(docs[which]))
                .show();
    }

    private void fetchDoc(String name) {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/docs?name=" + HttpApi.encode(name), 8000);
            final String text = r.ok() ? r.body : ("Could not load " + name + ": " + r.summary());
            ui.post(() -> showTextDialog(name, text));
        });
    }

    private void showTextDialog(String title, String text) {
        LinearLayout box = UiKit.col(this);
        box.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 8));
        TextView tv = UiKit.mono(this, text == null ? "" : text, 11.5f, UiKit.col(this, R.color.text));
        tv.setTextIsSelectable(true);
        box.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy", (d, w) -> copyText(title, text, false))
                .show();
    }

    // ---- Persistent memory & deterministic Skill Forge ----

    private HttpApi.Result blockingApi(String method, String path, String json) {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final HttpApi.Result[] out = new HttpApi.Result[1];
        io.execute(() -> {
            try {
                if ("GET".equals(method)) out[0] = HttpApi.get(prefs.url(), path, 8000);
                else out[0] = HttpApi.postJson(prefs.url(), path, json == null ? "{}" : json, 50000);
            } finally {
                latch.countDown();
            }
        });
        try { latch.await(55, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return out[0] == null ? new HttpApi.Result(0, "", "no response", 0) : out[0];
    }

    private HttpApi.Result blockingDelete(String path) {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final HttpApi.Result[] out = new HttpApi.Result[1];
        io.execute(() -> {
            try {
                out[0] = HttpApi.executeDelete(prefs.url(), path, 8000);
            } finally {
                latch.countDown();
            }
        });
        try { latch.await(12, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return out[0] == null ? new HttpApi.Result(0, "", "no response", 0) : out[0];
    }

    private void showMemoryDialog() {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/memory", 6000);
            String text = r.ok() ? formatMemory(r.body) : ("Could not load memory: " + r.summary());
            ui.post(() -> showTextDialog("Persistent memory", text));
        });
    }

    private void showRememberForm() {
        LinearLayout form = UiKit.col(this);
        form.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 8), UiKit.dp(this, 18), UiKit.dp(this, 8));
        EditText key = new EditText(this);
        key.setHint("Label (optional)");
        key.setSingleLine(true);
        EditText val = new EditText(this);
        val.setHint("What should JARVIS remember?");
        val.setMinLines(2);
        val.setMaxLines(5);
        form.addView(key);
        form.addView(val, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0, this));
        new AlertDialog.Builder(this)
                .setTitle("Remember…")
                .setView(form)
                .setPositiveButton("Store", (d, w) -> {
                    String v = val.getText().toString().trim();
                    if (v.length() == 0) return;
                    String k = key.getText().toString().trim();
                    if (k.length() == 0) k = v.substring(0, Math.min(48, v.length()));
                    final String keyFinal = k;
                    final String valFinal = v;
                    io.execute(() -> {
                        JSONObject body = new JSONObject();
                        try { body.put("key", keyFinal); body.put("value", valFinal); } catch (Exception ignored) {}
                        HttpApi.Result r = HttpApi.postJson(prefs.url(), "api/memory", body.toString(), 8000);
                        ui.post(() -> {
                            UiKit.toast(this, r.ok() ? "Noted, sir — remembered." : r.body);
                            if (r.ok()) showMemoryDialog();
                        });
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String formatMemory(String body) {
        try {
            JSONArray arr = new JSONObject(body).optJSONArray("entries");
            if (arr == null || arr.length() == 0) return "No stored memories, sir.\nSay 'remember …' to note something.";
            StringBuilder sb = new StringBuilder("Memory bank (" + arr.length() + " entries):\n");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                sb.append("• ").append(e.optString("key", "")).append(": ")
                    .append(e.optString("value", "")).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            return body;
        }
    }

    private void showSkillForgeDialog() {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/skills", 6000);
            String text = r.ok() ? formatSkills(r.body) : ("Could not load skills: " + r.summary());
            ui.post(() -> {
                LinearLayout box = UiKit.col(this);
                box.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 8));
                TextView tv = UiKit.mono(this, text + "\n\nPrompt templates only — no code execution.", 11.5f, UiKit.col(this, R.color.text));
                tv.setTextIsSelectable(true);
                box.addView(tv);
                Button distillBtn = UiKit.btn(this, "Distill from memory (review only)",
                        UiKit.col(this, R.color.mcu_panel), UiKit.col(this, R.color.cyan_soft),
                        UiKit.col(this, R.color.mcu_edge));
                distillBtn.setTextSize(12f);
                distillBtn.setOnClickListener(v -> showDistillReviewDialog());
                box.addView(distillBtn, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 10, 0, 0, this));
                new AlertDialog.Builder(this)
                        .setTitle("Skill Forge")
                        .setView(box)
                        .setPositiveButton("New skill", (d, w) -> showSkillForm())
                        .setNeutralButton("Run", (d, w) -> showSkillRunPicker())
                        .setNegativeButton("Close", null)
                        .show();
            });
        });
    }

    private void showDistillReviewDialog() {
        UiKit.toast(this, "Distilling recurring memories (review only)…");
        io.execute(() -> {
            JSONObject req = new JSONObject();
            try { req.put("min_uses", 2); } catch (Exception ignored) {}
            HttpApi.Result r = HttpApi.postJson(prefs.url(), "api/skills/distill", req.toString(), 10000);
            final String body = r.body;
            final boolean httpOk = r.ok();
            final String summary = r.summary();
            ui.post(() -> showDistillDraftReview(body, httpOk, summary));
        });
    }

    private void showDistillDraftReview(String body, boolean httpOk, String summary) {
        try {
            JSONObject o = new JSONObject(body == null || body.isEmpty() ? "{}" : body);
            String suggested = o.optString("suggested_name", "distilled-skill");
            String draftPrompt = o.optString("prompt", "");
            JSONArray evidence = o.optJSONArray("evidence");
            JSONArray drafts = o.optJSONArray("drafts");
            if (draftPrompt.isEmpty() && drafts != null && drafts.length() > 0) {
                JSONObject first = drafts.optJSONObject(0);
                if (first != null) {
                    suggested = first.optString("suggested_name", first.optString("name", suggested));
                    draftPrompt = first.optString("prompt", "");
                    evidence = first.optJSONArray("evidence");
                }
            }
            if (!httpOk || !o.optBoolean("ok", false) || draftPrompt.isEmpty()) {
                String msg = o.optString("error", "");
                if (msg.isEmpty()) msg = o.optString("reason", "");
                if (msg.isEmpty()) msg = httpOk
                        ? "No qualifying recurring memories yet. Save reusable memories and let them recur."
                        : summary;
                new AlertDialog.Builder(this)
                        .setTitle("Distill review")
                        .setMessage(msg + "\n\nNothing was saved.")
                        .setPositiveButton("Close", null)
                        .show();
                return;
            }
            final String initName = suggested.length() > 48 ? suggested.substring(0, 48) : suggested;
            final String initPrompt = draftPrompt.length() > 2000 ? draftPrompt.substring(0, 2000) : draftPrompt;
            StringBuilder ev = new StringBuilder("Evidence (memory key · uses):\n");
            if (evidence != null) {
                for (int i = 0; i < evidence.length(); i++) {
                    JSONObject e = evidence.optJSONObject(i);
                    if (e == null) continue;
                    ev.append("• ").append(e.optString("key", "")).append(" · uses ")
                            .append(e.optInt("uses", 0)).append('\n');
                }
            }
            LinearLayout box = UiKit.col(this);
            box.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 8));
            TextView badge = UiKit.mono(this, "T2 DRAFT · REVIEW ONLY · NOT SAVED\ncomposed_score "
                    + String.format(Locale.US, "%.2f", o.optDouble("composed_score", 0.0)), 11f,
                    UiKit.col(this, R.color.gold));
            box.addView(badge);
            final EditText name = new EditText(this);
            name.setSingleLine(true);
            name.setHint("Skill name");
            name.setText(initName);
            box.addView(name, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 6, 0, 0, this));
            final EditText prompt = new EditText(this);
            prompt.setHint("Prompt template");
            prompt.setMinLines(4);
            prompt.setMaxLines(8);
            prompt.setGravity(Gravity.TOP);
            prompt.setText(initPrompt);
            box.addView(prompt, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 6, 0, 0, this));
            TextView evTv = UiKit.mono(this, ev.toString(), 10.5f, UiKit.col(this, R.color.muted));
            evTv.setTextIsSelectable(true);
            box.addView(evTv, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0, this));
            final AlertDialog dlg = new AlertDialog.Builder(this)
                    .setTitle("Review distilled draft")
                    .setView(box)
                    .setPositiveButton("Review save…", null)
                    .setNegativeButton("Discard", (d, w) -> UiKit.toast(this, "Draft discarded — nothing written"))
                    .create();
            dlg.setOnShowListener(d -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String n = name.getText().toString().trim();
                String p = prompt.getText().toString().trim();
                if (n.isEmpty() || p.isEmpty()) { UiKit.toast(this, "Name and prompt are required"); return; }
                if (!n.matches("[A-Za-z0-9 _.-]+")) { UiKit.toast(this, "Invalid skill name characters"); return; }
                if (n.length() > 48 || p.length() > 2000) { UiKit.toast(this, "Name/prompt exceeds length limit"); return; }
                dlg.dismiss();
                confirmDistillSave(n, p);
            }));
            dlg.show();
        } catch (Exception e) {
            new AlertDialog.Builder(this)
                    .setTitle("Distill review")
                    .setMessage("Could not parse draft response. Nothing was saved.")
                    .setPositiveButton("Close", null)
                    .show();
        }
    }

    private void confirmDistillSave(final String n, final String p) {
        new AlertDialog.Builder(this)
                .setTitle("Confirm save skill?")
                .setMessage("Save prompt template \"" + n + "\" (" + p.length() + " chars)?\n\n"
                        + "If a skill with this name already exists, its prompt is updated. "
                        + "Prompt templates only — no code execution.")
                .setPositiveButton("CONFIRM SAVE", (d, w) -> {
                    io.execute(() -> {
                        JSONObject body = new JSONObject();
                        try { body.put("name", n); body.put("prompt", p); } catch (Exception ignored) {}
                        HttpApi.Result r = HttpApi.postJson(prefs.url(), "api/skills", body.toString(), 8000);
                        ui.post(() -> {
                            boolean saved = r.ok();
                            String err = r.summary();
                            try {
                                JSONObject jo = new JSONObject(r.body);
                                saved = saved && jo.optBoolean("ok", false);
                                if (jo.has("error")) err = jo.optString("error", err);
                            } catch (Exception ignored) {}
                            if (saved) {
                                UiKit.toast(this, "Skill saved: " + n);
                                showSkillForgeDialog();
                            } else {
                                UiKit.toast(this, "Save refused: " + err);
                            }
                        });
                    });
                })
                .setNegativeButton("Cancel", (d, w) -> UiKit.toast(this, "Save cancelled — nothing written"))
                .show();
    }

    private void showSkillForm() {
        LinearLayout form = UiKit.col(this);
        form.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 8), UiKit.dp(this, 18), UiKit.dp(this, 8));
        EditText name = new EditText(this);
        name.setHint("Skill name");
        name.setSingleLine(true);
        EditText prompt = new EditText(this);
        prompt.setHint("Reusable instruction / workflow prompt");
        prompt.setMinLines(3);
        prompt.setMaxLines(6);
        form.addView(name);
        form.addView(prompt, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0, this));
        new AlertDialog.Builder(this)
                .setTitle("Forge a skill")
                .setView(form)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    String p = prompt.getText().toString().trim();
                    if (n.length() == 0 || p.length() == 0) return;
                    io.execute(() -> {
                        JSONObject body = new JSONObject();
                        try { body.put("name", n); body.put("prompt", p); } catch (Exception ignored) {}
                        HttpApi.Result r = HttpApi.postJson(prefs.url(), "api/skills", body.toString(), 8000);
                        ui.post(() -> {
                            UiKit.toast(this, r.ok() ? "Skill forged, sir." : r.body);
                            if (r.ok()) showSkillForgeDialog();
                        });
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showSkillRunPicker() {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/skills", 6000);
            final String[] names = parseSkillNames(r.body);
            if (names.length == 0) {
                ui.post(() -> UiKit.toast(this, "No skills forged yet"));
                return;
            }
            ui.post(() -> new AlertDialog.Builder(this)
                    .setTitle("Run skill")
                    .setItems(names, (d, which) -> runSkillFromApk(names[which]))
                    .show());
        });
    }

    private void runSkillFromApk(String name) {
        fsm.dispatch(JarvisFsm.Event.CHAT_SEND, "skill · " + name);
        chatPanel().setSending(true, "Running skill " + name + "…");
        io.execute(() -> {
            JSONObject body = new JSONObject();
            try { body.put("name", name); body.put("agent", chatPanel().getAgent()); } catch (Exception ignored) {}
            HttpApi.Result r = HttpApi.postJson(prefs.url(), "api/skills/run", body.toString(), 60000);
            String parsed;
            try { parsed = new JSONObject(r.body).optString("reply", ""); } catch (Exception ignored) { parsed = ""; }
            final String skillReply = parsed.length() == 0 ? ("Skill failed: " + r.summary()) : parsed;
            ui.post(() -> {
                chatBusy.set(false);
                chatPanel().setSending(false, "");
                selectTab(TAB_CHAT);
                chatPanel().appendMessage("user", "Run skill: " + name, "skill");
                chatPanel().appendMessage("assistant", skillReply, "skill");
                fsm.dispatch(JarvisFsm.Event.TTS_DONE, "skill " + name + " complete");
                if (prefs.autoSpeak() && prefs.ttsEnabled()) tts.speak(skillReply, 1.0f);
            });
        });
    }

    private String[] parseSkillNames(String body) {
        try {
            JSONArray arr = new JSONObject(body).optJSONArray("skills");
            if (arr == null) return new String[0];
            String[] out = new String[arr.length()];
            for (int i = 0; i < arr.length(); i++) {
                JSONObject s = arr.optJSONObject(i);
                out[i] = s == null ? "" : s.optString("name", "");
            }
            return out;
        } catch (Exception e) {
            return new String[0];
        }
    }

    private String formatSkills(String body) {
        try {
            JSONArray arr = new JSONObject(body).optJSONArray("skills");
            if (arr == null || arr.length() == 0) return "No skills forged yet.";
            StringBuilder sb = new StringBuilder("Skill Forge (" + arr.length() + " skills):\n");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject s = arr.optJSONObject(i);
                if (s == null) continue;
                sb.append("• ").append(s.optString("name", ""))
                    .append(" [runs=").append(s.optInt("runs", 0)).append("]: ")
                    .append(s.optString("prompt", "")).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            return body;
        }
    }

    private void fetchTextDialog(final String title, final String path, final int timeoutMs) {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), path, timeoutMs);
            ui.post(() -> showTextDialog(title, r.ok() ? r.body : ("Request failed: " + r.summary())));
        });
    }

    private void showIndexDialog() {
        showIndexDialog("");
    }

    private void showIndexDialog(String initialQuery) {
        LinearLayout form = UiKit.col(this);
        form.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 8), UiKit.dp(this, 18), UiKit.dp(this, 8));
        EditText q = new EditText(this);
        q.setHint("Semantic index query… e.g. OmniRoute recovery");
        q.setText(initialQuery == null ? "" : initialQuery);
        q.setSingleLine(true);
        form.addView(q);
        new AlertDialog.Builder(this)
                .setTitle("Local semantic index")
                .setView(form)
                .setPositiveButton("Search", (d, w) -> {
                    final String query = q.getText().toString().trim();
                    io.execute(() -> {
                        HttpApi.Result r = HttpApi.get(prefs.url(),
                            "api/index?q=" + HttpApi.encode(query) + "&limit=8", 8000);
                        ui.post(() -> showTextDialog("Index · " + query,
                            r.ok() ? formatIndex(r.body) : ("Search failed: " + r.summary())));
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String formatIndex(String body) {
        try {
            JSONObject o = new JSONObject(body);
            JSONArray hits = o.optJSONArray("hits");
            if (hits == null || hits.length() == 0) return "No index hits.";
            StringBuilder sb = new StringBuilder("Indexed files: " + o.optInt("files") + "\n\n");
            for (int i = 0; i < hits.length(); i++) {
                JSONObject h = hits.optJSONObject(i);
                if (h == null) continue;
                sb.append(h.optString("path", "")).append(':').append(h.optInt("line", 1))
                    .append(" [").append(h.optDouble("score", 0)).append("]\n  ")
                    .append(h.optString("snippet", "")).append("\n\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return body;
        }
    }

    private void showDraftForm() {
        LinearLayout form = UiKit.col(this);
        form.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 8), UiKit.dp(this, 18), UiKit.dp(this, 8));
        EditText path = new EditText(this);
        path.setHint("README.md / CHANGELOG.md / docs/*.md / agents/*.md");
        path.setText("README.md");
        path.setSingleLine(true);
        EditText note = new EditText(this);
        note.setHint("Reviewable note to append (no code/shell/secrets)");
        note.setMinLines(3);
        form.addView(path);
        form.addView(note, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0, this));
        new AlertDialog.Builder(this)
                .setTitle("MCU Draft · review before save")
                .setView(form)
                .setPositiveButton("Preview", (d, w) -> {
                    final String p = path.getText().toString().trim();
                    final String ins = note.getText().toString().trim();
                    if (p.length() == 0 || ins.length() == 0) return;
                    io.execute(() -> {
                        JSONObject body = new JSONObject();
                        try { body.put("path", p); body.put("instruction", ins); } catch (Exception ignored) {}
                        HttpApi.Result r = HttpApi.postJson(prefs.url(), "api/draft", body.toString(), 8000);
                        final String text = r.ok() ? formatDraft(r.body) : ("Draft failed: " + r.summary());
                        ui.post(() -> new AlertDialog.Builder(this)
                                .setTitle("Draft diff · " + p)
                                .setMessage(text.length() > 1800 ? text.substring(0, 1800) + "…" : text)
                                .setPositiveButton("Apply", (dd, ww) -> io.execute(() -> {
                                    JSONObject c = new JSONObject();
                                    try { c.put("path", p); c.put("instruction", ins); c.put("confirm", true); }
                                    catch (Exception ignored) {}
                                    HttpApi.Result applied = HttpApi.postJson(prefs.url(), "api/draft", c.toString(), 8000);
                                    ui.post(() -> UiKit.toast(this,
                                        applied.ok() ? "Draft applied · backup saved" : applied.body));
                                }))
                                .setNegativeButton("Reject", null)
                                .show());
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String formatDraft(String body) {
        try {
            JSONObject o = new JSONObject(body);
            return o.optString("diff", o.optString("error", body));
        } catch (Exception e) {
            return body;
        }
    }

    private void fetchPostDialog(final String title, final String path, final String body) {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.postJson(prefs.url(), path, body, 8000);
            ui.post(() -> showTextDialog(title, r.ok() ? r.body : ("Failed: " + r.summary())));
        });
    }

    private void showApprovalsDialog() {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/approvals", 6000);
            final String text = r.ok() ? r.body : ("Failed: " + r.summary());
            ui.post(() -> {
                LinearLayout box = UiKit.col(this);
                box.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 8));
                TextView tv = UiKit.mono(this, text, 11f, UiKit.col(this, R.color.cyan_soft));
                tv.setTextIsSelectable(true);
                box.addView(tv);
                new AlertDialog.Builder(this)
                        .setTitle("Approval cards (T2/T3)")
                        .setView(box)
                        .setPositiveButton("Allow latest", (d, w) -> respondLatestApproval("allow"))
                        .setNeutralButton("Deny latest", (d, w) -> respondLatestApproval("deny"))
                        .setNegativeButton("Close", null)
                        .show();
            });
        });
    }

    private void respondLatestApproval(final String decision) {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/approvals", 6000);
            String id = "";
            try { JSONArray arr = new JSONObject(r.body).optJSONArray("approvals");
                if (arr != null && arr.length() > 0) id = arr.optJSONObject(0).optString("id", ""); }
            catch (Exception ignored) {}
            if (id.length() == 0) return;
            JSONObject body = new JSONObject();
            try { body.put("id", id); body.put("decision", decision); } catch (Exception ignored) {}
            HttpApi.Result res = HttpApi.postJson(prefs.url(), "api/approvals/respond", body.toString(), 6000);
            ui.post(() -> UiKit.toast(this, res.ok() ? "Approval " + decision : res.body));
        });
    }

    private void showTasksDialog() {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/desk", 6000);
            final String text = r.ok() ? formatDesk(r.body) : ("Failed: " + r.summary());
            ui.post(() -> {
                LinearLayout form = UiKit.col(this);
                form.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 8));
                EditText input = new EditText(this);
                input.setHint("Add a Desk task…");
                input.setSingleLine(true);
                TextView tv = UiKit.mono(this, text, 11f, UiKit.col(this, R.color.cyan_soft));
                tv.setTextIsSelectable(true);
                form.addView(tv);
                form.addView(input, UiKit.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 10, 0, 0, this));
                new AlertDialog.Builder(this)
                        .setTitle("Desk · tasks & notes")
                        .setView(form)
                        .setPositiveButton("Add task", (d, w) -> {
                            String t = input.getText().toString().trim();
                            if (t.length() == 0) return;
                            io.execute(() -> {
                                JSONObject body = new JSONObject();
                                try { body.put("text", t); } catch (Exception ignored) {}
                                HttpApi.Result res = HttpApi.postJson(prefs.url(), "api/desk/tasks", body.toString(), 6000);
                                ui.post(() -> { UiKit.toast(this, res.ok() ? "Task added" : res.body); showTasksDialog(); });
                            });
                        })
                        .setNegativeButton("Close", null)
                        .show();
            });
        });
    }

    private String formatDesk(String body) {
        try {
            JSONObject o = new JSONObject(body);
            JSONArray tasks = o.optJSONArray("tasks");
            JSONArray notes = o.optJSONArray("notes");
            StringBuilder sb = new StringBuilder("TASKS\n");
            if (tasks == null || tasks.length() == 0) sb.append("  none\n");
            for (int i = 0; i < (tasks == null ? 0 : tasks.length()); i++) {
                JSONObject t = tasks.optJSONObject(i);
                if (t != null) sb.append(t.optBoolean("done") ? " [x] " : " [ ] ").append(t.optString("text", "")).append('\n');
            }
            sb.append("\nNOTES\n");
            if (notes == null || notes.length() == 0) sb.append("  none\n");
            for (int i = 0; i < (notes == null ? 0 : notes.length()); i++) {
                JSONObject n = notes.optJSONObject(i);
                if (n != null) sb.append(" • ").append(n.optString("text", "")).append('\n');
            }
            return sb.toString();
        } catch (Exception e) { return body; }
    }

    private void cycleLanguage() {
        String lang = prefs.nextTtsLanguage();
        prefs.setTtsLanguage(lang);
        tts.setLanguage(lang);
        UiKit.toast(this, "Language: " + ("bn-IN".equals(lang) ? "Bengali (bn-IN)" : "English (UK)"));
    }

    private void showQuickActions() {
        String[] items = {
            "Open HUD", "Speak (Voice)", "Chat input", "Run self-heal", "Recheck health",
            "Fix connection", "Change server URL", "Copy start command", "Copy diagnostics",
            "Share diagnostics", "Local help", "Open Termux", "Clear WebView data",
            "Persistent memory", "Skill Forge", "Tactical briefing",
            "Semantic index", "Cyber scan", "Canonical stack map"
        };
        new AlertDialog.Builder(this)
                .setTitle("Quick actions")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: selectTab(TAB_DECK); break;
                        case 1: selectTab(TAB_VOICE); toggleMic(); break;
                        case 2: selectTab(TAB_CHAT); chatPanel().focusInput(); break;
                        case 3: runSelfHeal(); break;
                        case 4: refreshHealth(); refreshStatus(); break;
                        case 5: fixConnection(); break;
                        case 6: showServerDialog(); break;
                        case 7: copyText("Start command", START_CMD, true); break;
                        case 8: copyText("Diagnostics", buildDiagnosticsJson(), true); break;
                        case 9: shareText("JARVIS diagnostics", buildDiagnosticsJson()); break;
                        case 10: showTextDialog("Local help", buildLocalHelp()); break;
                        case 11: openTermuxApp(); break;
                        case 12: if (hud != null) hud.clearWebData(); UiKit.toast(this, "WebView data cleared"); break;
                        case 13: showMemoryDialog(); break;
                        case 14: showSkillForgeDialog(); break;
                        case 15: fetchTextDialog("Tactical briefing", "api/briefing", 6000); break;
                        case 16: showIndexDialog(); break;
                        case 17: fetchTextDialog("Cyber protection", "api/cyber/scan", 8000); break;
                        case 18: fetchTextDialog("Canonical stack map", "api/stack/map", 6000); break;
                        default: break;
                    }
                })
                .show();
    }

    private void runSelfHeal() {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.postJson(prefs.url(), "api/selfheal/run", "{}", 12000);
            String text;
            if (r.ok()) {
                try {
                    JSONObject j = new JSONObject(r.body);
                    JSONArray issues = j.optJSONArray("issues");
                    int n = issues == null ? 0 : issues.length();
                    text = "healthy=" + j.optInt("healthy", -1) + " · issues=" + n
                            + (n > 0 ? "\n" + issues.toString(2) : "\nAll services healthy or auth-required.");
                } catch (Exception e) {
                    text = r.body;
                }
            } else {
                text = "Self-heal failed: " + r.summary();
            }
            final String report = text;
            ui.post(() -> showTextDialog("Self-heal report", report));
        });
    }

    private void showLastSelfHeal() {
        io.execute(() -> {
            HttpApi.Result r = HttpApi.get(prefs.url(), "api/selfheal/last", 6000);
            final String text = r.ok() ? r.body : ("No last self-heal: " + r.summary());
            ui.post(() -> showTextDialog("Self-heal last", text));
        });
    }

    private void fixConnection() {
        io.execute(() -> {
            List<String> candidates = new ArrayList<>();
            candidates.add(prefs.url());
            for (String u : Prefs.PRESET_URLS) if (!candidates.contains(u)) candidates.add(u);
            String winner = null;
            HttpApi.Result best = null;
            for (String u : candidates) {
                HttpApi.Result r = HttpApi.get(u, "api/version", 2000);
                if (r.ok() && r.body.contains("iron-jarvis")) {
                    winner = u;
                    best = r;
                    break;
                }
            }
            final String chosen = winner;
            final String detail = best == null ? "No reachable iron-jarvis server on loopback or LAN presets." : "Reachable in " + best.ms + "ms";
            ui.post(() -> {
                if (chosen != null) {
                    prefs.setUrl(chosen);
                    updatePanels();
                    if (hud != null) hud.loadHome();
                    refreshHealth();
                    UiKit.toast(this, "Connected: " + chosen);
                } else {
                    showTextDialog("Fix connection", "No reachable HUD server.\n" + detail
                            + "\n\nStart locally:\n" + START_CMD
                            + "\n\nThen tap Recheck health or Change server URL.");
                }
            });
        });
    }

    private String buildDiagnosticsJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("app", "com.ironjarvis.deck");
            o.put("version", appVersion());
            o.put("server_url", prefs.url());
            JarvisFsm.Snapshot s = fsm.snapshot();
            o.put("online", s.online);
            o.put("latency_ms", lastLatency);
            o.put("mcu_state", s.state.name());
            o.put("mcu_transitions", s.transitions);
            o.put("orb_state", s.mode());
            o.put("orb_detail", s.detail);
            o.put("focus_mode", focusMode);
            o.put("display_hz", Math.round(deviceReport.getRefreshHz()));
            o.put("orb_fps", Math.round(orbFps()));
            o.put("tts", tts.getVoiceSummary());
            o.put("last_status", prefs.lastStatusLine());
            o.put("last_error", prefs.lastError());
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("device", Build.MANUFACTURER + " " + Build.MODEL);
            return o.toString(2);
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    private String buildLocalHelp() {
        return "JARVIS Deck · offline help\n\n"
                + "Tabs: Deck (native status), Chat (local bridge), Voice (Hex STT + UK TTS), "
                + "HUD (persistent WebView with Thinking Orbs), System (diagnostics).\n\n"
                + "Server URL: " + prefs.url() + "\n"
                + "Start: " + START_CMD + "\n\n"
                + "Deep links: agentdeck://set-server, agentdeck://fix-connection, "
                + "agentdeck://local-diagnostics, agentdeck://quick-actions, agentdeck://recheck-health,\n"
                + "mcu://state, mcu://diag, mcu://reset, mcu://theme, mcu://memory, mcu://skills,\n"
                + "mcu://focus, mcu://report, mcu://briefing, mcu://index?q=…,\n"
                + "mcu://cyber, mcu://map, mcu://draft\n\n"
                + "V3Code-inspired core: /api/memory (tiered), /api/index (hybrid retrieval),\n"
                + "/api/context, /api/cyber/scan, /api/draft (review before save),\n"
                + "/api/stack/map (V3Code · iCode · Termux canonical owners).\n"
                + "jarvis://tab/chat, jarvis://speak?text=hello\n\n"
                + "Persistent memory: say 'remember …' or 'recall', or use System › Memory.\n"
                + "Skill Forge: reusable prompt templates (no code execution) in System › Skill forge.\n"
                + "Focus mode: in-app Edge Beacon + Command Dock, 0% orb animation, 60s polling, no system overlay.\n"
                + "Guardrails: secrets and clipboard contents are never read or stored; memory rejects tokens/keys.\n"
                + "Legacy JS bridges: DeckBridge, DeckNative, JarvisNative.\n"
                + "Mic audio is sent to /api/voice/turn (or /api/voice/transcribe for dictation) and never retained.";
    }

    private void copyText(String label, String text, boolean toast) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(label, text == null ? "" : text));
            if (toast) UiKit.toast(this, label + " copied");
        } catch (Exception e) {
            UiKit.toast(this, "Clipboard unavailable");
        }
    }

    private void shareText(String title, String text) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, title);
            i.putExtra(Intent.EXTRA_TEXT, text == null ? "" : text);
            startActivity(Intent.createChooser(i, title));
        } catch (Exception e) {
            UiKit.toast(this, "Share unavailable");
        }
    }

    private void openTermuxApp() {
        try {
            PackageManager pm = getPackageManager();
            Intent i = pm.getLaunchIntentForPackage("com.termux");
            if (i == null) {
                UiKit.toast(this, "Termux not installed");
                return;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            UiKit.toast(this, "Cannot launch Termux");
        }
    }

    private void vibrate(long ms) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) v.vibrate(ms);
        } catch (Exception ignored) {
        }
    }

    private void applyKeepAwake(boolean keep) {
        if (keep) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void applyBrightness(int percent) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = percent < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                : Math.max(0.01f, Math.min(1.0f, percent / 100f));
        getWindow().setAttributes(lp);
    }

    private String appVersion() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    // ---- JarvisBridge.Host ----

    @Override public String bridgeAppVersion() { return appVersion(); }
    @Override public String bridgeServerUrl() { return prefs.url(); }
    @Override public String bridgeLastHealth() { return prefs.lastHealthJson(); }
    @Override public String bridgeStatusLine() { return prefs.lastStatusLine(); }
    @Override public String bridgeSavedServers() { return prefs.savedServersJson(); }
    @Override public String bridgeDiagnostics() { return buildDiagnosticsJson(); }
    @Override public boolean bridgeIsOnline() { return fsm.isOnline(); }
    @Override public String bridgeGetMcuTelemetry() { return fsm.telemetry().toJson(appVersion()); }
    @Override public String bridgeGetDeviceReport() { return deviceReport.toJson(
        appVersion(), fsm.isOnline(), lastLatency, fsm.state().name(), focusMode,
        orbFps(), true, tts.isReady()); }
    @Override public String bridgeGetDeviceTelemetry() { return deviceReport.telemetryJson(); }
    @Override public void bridgeSetFocusMode(boolean on) { ui.post(() -> setFocusMode(on, false)); }
    @Override public boolean bridgeIsFocusMode() { return focusMode; }
    @Override public String bridgeSearchIndex(String query) {
        return blockingApi("GET", "api/index?q=" + HttpApi.encode(query) + "&limit=8", null).body;
    }
    @Override public String bridgeCyberScan() { return blockingApi("GET", "api/cyber/scan", null).body; }
    @Override public String bridgeGetStackMap() { return blockingApi("GET", "api/stack/map", null).body; }
    @Override public String bridgeGetBriefing() { return blockingApi("GET", "api/briefing", null).body; }
    @Override public void bridgeStopStream() { ui.post(this::onChatStop); }
    @Override public String bridgeUndoLast() { return blockingApi("POST", "api/undo", "{}").body; }
    @Override public String bridgeGetAudit() { return blockingApi("GET", "api/audit?limit=50", null).body; }
    @Override public String bridgeGetApprovals() { return blockingApi("GET", "api/approvals", null).body; }
    @Override public String bridgeGetDesk() { return blockingApi("GET", "api/desk", null).body; }
    @Override public void bridgeSetTtsLanguage(String tag) {
        ui.post(() -> { prefs.setTtsLanguage(tag); tts.setLanguage(tag); });
    }
    @Override public void bridgeToggleChrome() { ui.post(() -> setDeckChrome(!deckChromeVisible)); }
    @Override public boolean bridgeIsChromeVisible() { return deckChromeVisible; }
    @Override public void bridgeOpenDialer() {
        ui.post(() -> {
            try { startActivity(new Intent(Intent.ACTION_DIAL)); }
            catch (Exception e) { UiKit.toast(this, "Dialer unavailable"); }
        });
    }
    @Override public void bridgeOpenNotificationSettings() {
        ui.post(() -> {
            // Detail deep link lands on this listener's toggle (API 27+); fall back to
            // the full listener list, then app notification settings.
            if (Build.VERSION.SDK_INT >= 27) {
                try {
                    Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                    new ComponentName(this, JarvisNotificationCounter.class));
                    startActivity(detail);
                    return;
                } catch (Exception ignored) {}
            }
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (Exception e) {
                try { startActivity(new Intent("android.settings.NOTIFICATION_SETTINGS")); }
                catch (Exception ignored) {}
            }
        });
    }
    @Override public String bridgeAddDeskTask(String text) {
        try { JSONObject o = new JSONObject(); o.put("text", text);
            return blockingApi("POST", "api/desk/tasks", o.toString()).body; }
        catch (Exception e) { return "{\"ok\":false}"; }
    }
    @Override public void bridgeResetMcu() { ui.post(() -> { fsm.reset(); UiKit.toast(this, "MCU core reset"); }); }
    @Override public void bridgeSetMcuTheme(String theme) { ui.post(() -> { prefs.setTheme(theme); applyMcuTheme(); }); }
    @Override public void bridgeShowMemory() { ui.post(this::showMemoryDialog); }
    @Override public void bridgeShowSkillForge() { ui.post(this::showSkillForgeDialog); }
    @Override public String bridgeRemember(String key, String value) {
        try {
            JSONObject o = new JSONObject();
            o.put("key", key); o.put("value", value);
            return blockingApi("POST", "api/memory", o.toString()).body;
        } catch (Exception e) { return "{\"ok\":false,\"error\":\"" + e.getMessage() + "\"}"; }
    }
    @Override public String bridgeRecall() { return blockingApi("GET", "api/memory", null).body; }
    @Override public String bridgeForgeSkill(String name, String prompt) {
        try {
            JSONObject o = new JSONObject();
            o.put("name", name); o.put("prompt", prompt);
            return blockingApi("POST", "api/skills", o.toString()).body;
        } catch (Exception e) { return "{\"ok\":false,\"error\":\"" + e.getMessage() + "\"}"; }
    }
    @Override public String bridgeRunSkill(String name) {
        try {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("agent", chatPanel().getAgent());
            return blockingApi("POST", "api/skills/run", o.toString()).body;
        } catch (Exception e) { return "{\"ok\":false,\"error\":\"" + e.getMessage() + "\"}"; }
    }
    @Override public void bridgeCopyText(String text) { copyText("JARVIS", text, false); }
    @Override public void bridgeShareText(String title, String text) { shareText(title, text); }
    @Override public void bridgeSpeak(String text, float rate) { tts.speak(text, rate); }
    @Override public void bridgeStopSpeaking() { tts.stop(); }
    @Override public void bridgeVibrate(long ms) { vibrate(ms); }
    @Override public void bridgeReloadHud() { ui.post(() -> getHud().reloadHome()); }
    @Override public boolean bridgeGoBack() {
        if (hud == null) return false;
        final AtomicBoolean did = new AtomicBoolean(false);
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        ui.post(() -> {
            try { did.set(hud.goBack()); } finally { latch.countDown(); }
        });
        try { latch.await(1, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return did.get();
    }
    @Override public void bridgeOpenServerSettings() { ui.post(this::showServerDialog); }
    @Override public void bridgeOpenTermux() { ui.post(this::openTermuxApp); }
    @Override public void bridgeOpenUrl(String url) { ui.post(() -> onOpenExternal(url)); }
    @Override public void bridgeOpenTab(String name) {
        ui.post(() -> {
            for (int i = 0; i < TAB_NAMES.length; i++) {
                if (TAB_NAMES[i].equalsIgnoreCase(name)) {
                    selectTab(i);
                    return;
                }
            }
        });
    }
    @Override public void bridgeSetBrightness(int percent) { ui.post(() -> applyBrightness(percent)); }
    @Override public void bridgeSetKeepAwake(boolean keep) { ui.post(() -> { prefs.setKeepAwake(keep); applyKeepAwake(keep); }); }
    @Override public void bridgeSetStatus(String s) { ui.post(() -> UiKit.toast(this, s)); }
    @Override public void bridgeSetOrbState(String state, String detail) {
        ui.post(() -> {
            String s = state == null ? "idle" : state.toLowerCase(Locale.US);
            JarvisFsm.Event ev;
            switch (s) {
                case "listening": ev = JarvisFsm.Event.MIC_START; break;
                case "working":
                case "thinking":
                case "reasoning":
                case "searching": ev = JarvisFsm.Event.CHAT_SEND; break;
                case "transcribing": ev = JarvisFsm.Event.MIC_AUDIO; break;
                case "speaking": ev = JarvisFsm.Event.TTS_START; break;
                case "error":
                case "fault": ev = JarvisFsm.Event.FAULT; break;
                case "offline": ev = JarvisFsm.Event.SERVER_OFFLINE; break;
                default: ev = JarvisFsm.Event.TTS_DONE; break;
            }
            fsm.dispatch(ev, detail);
        });
    }
    @Override public void bridgeStartVoice() { ui.post(() -> { selectTab(TAB_VOICE); toggleMic(); }); }
    @Override public void bridgeStopVoice() { ui.post(() -> { if (recorder.isRecording()) recorder.stop(); }); }
    @Override public void bridgeToast(String msg) { ui.post(() -> UiKit.toast(this, msg)); }
    @Override public void bridgeNotify(String title, String message) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "JARVIS", NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification n = new android.app.Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(1001, n);
        } catch (Exception ignored) {
        }
    }

    @Override
    public String bridgeShellInfo() {
        return buildDiagnosticsJson();
    }
}
