package com.ironjarvis.deck;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Registered under DeckBridge, DeckNative and JarvisNative.
 * Preserves the exact legacy deck.agent.app bridge surface and adds JARVIS native controls.
 */
public final class JarvisBridge {
    public interface Host {
        String bridgeAppVersion();
        String bridgeServerUrl();
        String bridgeLastHealth();
        String bridgeShellInfo();
        String bridgeStatusLine();
        String bridgeSavedServers();
        String bridgeDiagnostics();
        String bridgeGetMcuTelemetry();
        String bridgeGetDeviceReport();
        String bridgeGetDeviceTelemetry();
        void bridgeSetFocusMode(boolean on);
        boolean bridgeIsFocusMode();
        String bridgeSearchIndex(String query);
        String bridgeCyberScan();
        String bridgeGetStackMap();
        String bridgeGetBriefing();
        void bridgeStopStream();
        String bridgeUndoLast();
        String bridgeGetAudit();
        String bridgeGetApprovals();
        String bridgeGetDesk();
        String bridgeAddDeskTask(String text);
        void bridgeSetTtsLanguage(String tag);
        void bridgeToggleChrome();
        boolean bridgeIsChromeVisible();
        void bridgeRequestCallPermission();
        void bridgeOpenNotificationSettings();
        void bridgeResetMcu();
        void bridgeSetMcuTheme(String theme);
        void bridgeShowMemory();
        void bridgeShowSkillForge();
        String bridgeRemember(String key, String value);
        String bridgeRecall();
        String bridgeForgeSkill(String name, String prompt);
        String bridgeRunSkill(String name);
        boolean bridgeIsOnline();
        void bridgeCopyText(String text);
        void bridgeShareText(String title, String text);
        void bridgeSpeak(String text, float rate);
        void bridgeStopSpeaking();
        void bridgeVibrate(long ms);
        void bridgeReloadHud();
        boolean bridgeGoBack();
        void bridgeOpenServerSettings();
        void bridgeOpenTermux();
        void bridgeOpenUrl(String url);
        void bridgeOpenTab(String name);
        void bridgeSetBrightness(int percent);
        void bridgeSetKeepAwake(boolean keep);
        void bridgeSetStatus(String s);
        void bridgeSetOrbState(String state, String detail);
        void bridgeStartVoice();
        void bridgeStopVoice();
        void bridgeToast(String msg);
        void bridgeNotify(String title, String message);
    }

    private final Host host;
    private final Context appContext;

    public JarvisBridge(Host host, Context context) {
        this.host = host;
        this.appContext = context.getApplicationContext();
    }

    // ---- Legacy DeckBridge / DeckNative surface ----

    @JavascriptInterface
    public String getAppVersion() {
        return safeStr(host.bridgeAppVersion(), "1.0.0");
    }

    @JavascriptInterface
    public String getLastHealth() {
        String s = safeStr(host.bridgeLastHealth(), "");
        return s.length() == 0 ? "{}" : s;
    }

    @JavascriptInterface
    public String getServerUrl() {
        return safeStr(host.bridgeServerUrl(), Prefs.DEFAULT_URL);
    }

    @JavascriptInterface
    public String getShellInfo() {
        return safeStr(host.bridgeShellInfo(), "{}");
    }

    @JavascriptInterface
    public String getStatus() {
        return safeStr(host.bridgeStatusLine(), "");
    }

    @JavascriptInterface
    public boolean saveFile(String filename, String content) {
        try {
            String name = sanitizeFilename(filename);
            byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
            String mime = guessMime(name);
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/IronJarvis");
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = appContext.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return false;
                OutputStream os = appContext.getContentResolver().openOutputStream(uri);
                if (os == null) return false;
                try {
                    os.write(bytes);
                    os.flush();
                } finally {
                    try { os.close(); } catch (Exception ignored) {}
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Downloads.IS_PENDING, 0);
                appContext.getContentResolver().update(uri, done, null, null);
                return true;
            } else {
                File dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = appContext.getFilesDir();
                if (!dir.exists() && !dir.mkdirs()) return false;
                File f = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(f);
                try {
                    fos.write(bytes);
                    fos.flush();
                } finally {
                    try { fos.close(); } catch (Exception ignored) {}
                }
                return f.exists() && f.length() == bytes.length;
            }
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public String getSavedServers() {
        return safeStr(host.bridgeSavedServers(), "[]");
    }

    @JavascriptInterface
    public String localDiagnosticsSnapshot() {
        return safeStr(host.bridgeDiagnostics(), "{}");
    }

    @JavascriptInterface
    public String getMcuTelemetry() {
        return safeStr(host.bridgeGetMcuTelemetry(), "{}");
    }

    @JavascriptInterface
    public void resetMcu() {
        try { host.bridgeResetMcu(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void setMcuTheme(String theme) {
        try { host.bridgeSetMcuTheme(safeStr(theme, "mk7")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public String getDeviceReport() {
        return safeStr(host.bridgeGetDeviceReport(), "{}");
    }

    @JavascriptInterface
    public String getDeviceTelemetry() {
        return safeStr(host.bridgeGetDeviceTelemetry(), "{}");
    }

    @JavascriptInterface
    public void setFocusMode(boolean on) {
        try { host.bridgeSetFocusMode(on); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public boolean isFocusMode() {
        try { return host.bridgeIsFocusMode(); } catch (Exception e) { return false; }
    }

    @JavascriptInterface
    public String searchIndex(String query) {
        try { return safeStr(host.bridgeSearchIndex(safeStr(query, "")), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public String cyberScan() {
        try { return safeStr(host.bridgeCyberScan(), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public String getStackMap() {
        try { return safeStr(host.bridgeGetStackMap(), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public String getBriefing() {
        try { return safeStr(host.bridgeGetBriefing(), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public void stopStream() {
        try { host.bridgeStopStream(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public String undoLast() {
        try { return safeStr(host.bridgeUndoLast(), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public String getAudit() {
        try { return safeStr(host.bridgeGetAudit(), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public String getApprovals() {
        try { return safeStr(host.bridgeGetApprovals(), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public String getDesk() {
        try { return safeStr(host.bridgeGetDesk(), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public String addDeskTask(String text) {
        try { return safeStr(host.bridgeAddDeskTask(safeStr(text, "")), "{}"); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    @JavascriptInterface
    public void setTtsLanguage(String tag) {
        try { host.bridgeSetTtsLanguage(safeStr(tag, "en-GB")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void toggleChrome() {
        try { host.bridgeToggleChrome(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public boolean isChromeVisible() {
        try { return host.bridgeIsChromeVisible(); } catch (Exception e) { return false; }
    }

    @JavascriptInterface
    public void requestCallPermission() {
        try { host.bridgeRequestCallPermission(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void openNotificationSettings() {
        try { host.bridgeOpenNotificationSettings(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void showMemory() {
        try { host.bridgeShowMemory(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void showSkillForge() {
        try { host.bridgeShowSkillForge(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public String remember(String key, String value) {
        try { return safeStr(host.bridgeRemember(safeStr(key, ""), safeStr(value, "")), "{}"); }
        catch (Exception e) { return "{\"ok\":false,\"error\":\"" + safeStr(e.getMessage(), "error") + "\"}"; }
    }

    @JavascriptInterface
    public String recall() {
        try { return safeStr(host.bridgeRecall(), "{}"); }
        catch (Exception e) { return "{\"ok\":false,\"error\":\"" + safeStr(e.getMessage(), "error") + "\"}"; }
    }

    @JavascriptInterface
    public String forgeSkill(String name, String prompt) {
        try { return safeStr(host.bridgeForgeSkill(safeStr(name, ""), safeStr(prompt, "")), "{}"); }
        catch (Exception e) { return "{\"ok\":false,\"error\":\"" + safeStr(e.getMessage(), "error") + "\"}"; }
    }

    @JavascriptInterface
    public String runSkill(String name) {
        try { return safeStr(host.bridgeRunSkill(safeStr(name, "")), "{}"); }
        catch (Exception e) { return "{\"ok\":false,\"error\":\"" + safeStr(e.getMessage(), "error") + "\"}"; }
    }

    @JavascriptInterface
    public boolean isOnline() {
        try { return host.bridgeIsOnline(); } catch (Exception e) { return false; }
    }

    // ---- Interaction, TTS, navigation ----

    @JavascriptInterface
    public void copyText(String text) {
        try { host.bridgeCopyText(safeStr(text, "")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void shareText(String text) {
        try { host.bridgeShareText("JARVIS", safeStr(text, "")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void shareText(String title, String text) {
        try { host.bridgeShareText(safeStr(title, "JARVIS"), safeStr(text, "")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void speak(String text) {
        try { host.bridgeSpeak(safeStr(text, ""), 1.0f); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void speak(String text, float rate) {
        try { host.bridgeSpeak(safeStr(text, ""), rate); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void stopSpeaking() {
        try { host.bridgeStopSpeaking(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void vibrate() {
        try { host.bridgeVibrate(35L); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void vibrate(long ms) {
        try { host.bridgeVibrate(Math.max(10L, Math.min(2000L, ms))); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void reload() {
        try { host.bridgeReloadHud(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public boolean goBack() {
        try { return host.bridgeGoBack(); } catch (Exception e) { return false; }
    }

    @JavascriptInterface
    public void openSettings() {
        try { host.bridgeOpenServerSettings(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void openTermux() {
        try { host.bridgeOpenTermux(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void openUrl(String url) {
        try { host.bridgeOpenUrl(safeStr(url, "")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void openTab(String name) {
        try { host.bridgeOpenTab(safeStr(name, "deck")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void setBrightness(int percent) {
        try { host.bridgeSetBrightness(percent); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void keepScreenOn(boolean keep) {
        try { host.bridgeSetKeepAwake(keep); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void setStatus(String s) {
        try { host.bridgeSetStatus(safeStr(s, "")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void setOrbState(String state, String detail) {
        try { host.bridgeSetOrbState(safeStr(state, "idle"), safeStr(detail, "")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void startVoice() {
        try { host.bridgeStartVoice(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void stopVoice() {
        try { host.bridgeStopVoice(); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void toast(String msg) {
        try { host.bridgeToast(safeStr(msg, "")); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void notify(String title, String message) {
        try { host.bridgeNotify(safeStr(title, "JARVIS"), safeStr(message, "")); } catch (Exception ignored) {}
    }

    private static String safeStr(String s, String fallback) {
        return s == null ? fallback : s;
    }

    private static String sanitizeFilename(String raw) {
        String name = raw == null ? "jarvis-note.txt" : raw.replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.startsWith(".")) name = "jarvis_" + name;
        if (name.length() == 0) name = "jarvis-note.txt";
        if (name.length() > 120) name = name.substring(name.length() - 120);
        return name;
    }

    private static String guessMime(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".md")) return "text/markdown";
        return "text/plain";
    }
}
