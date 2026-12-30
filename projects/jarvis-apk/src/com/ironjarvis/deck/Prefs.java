package com.ironjarvis.deck;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Canonical SharedPreferences owner. Stores server URL, flags, and bounded health history. */
public final class Prefs {
    private static final String FILE = "iron_jarvis_deck";
    private static final String KEY_URL = "server_url";
    private static final String KEY_SAVED = "saved_servers";
    private static final String KEY_TTS = "tts_enabled";
    private static final String KEY_AUTO_SPEAK = "auto_speak";
    private static final String KEY_LAST_HEALTH = "last_health_json";
    private static final String KEY_LAST_STATUS = "last_status_line";
    private static final String KEY_LAST_OK_MS = "last_health_ok_ms";
    private static final String KEY_LAST_ERR = "last_error";
    private static final String KEY_CONN_HIST = "conn_history";
    private static final String KEY_KEEP_AWAKE = "keep_awake";
    private static final String KEY_THEME = "mcu_theme";
    private static final String KEY_FOCUS = "focus_mode";
    private static final String KEY_USER = "user_name";
    private static final String KEY_LANG = "tts_language";

    public static final String DEFAULT_URL = "http://127.0.0.1:8099/";
    public static final String[] PRESET_URLS = {
        "http://127.0.0.1:8099/",
        "http://127.0.0.1:8080/",
        "http://10.0.2.2:8099/",
        "http://192.168.1.2:8099/"
    };

    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        this.sp = ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String normalizeUrl(String raw) {
        if (raw == null) return DEFAULT_URL;
        String s = raw.trim();
        if (s.length() == 0) return DEFAULT_URL;
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            if (s.contains("://")) return DEFAULT_URL; // reject javascript:, file:, etc.
            s = "http://" + s;
        }
        try {
            String host = android.net.Uri.parse(s).getHost();
            if (host == null || host.length() == 0) return DEFAULT_URL;
        } catch (Exception e) {
            return DEFAULT_URL;
        }
        while (s.endsWith("/") && s.length() > s.indexOf("://") + 3) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "/";
    }

    public String url() {
        return normalizeUrl(sp.getString(KEY_URL, DEFAULT_URL));
    }

    public void setUrl(String raw) {
        String u = normalizeUrl(raw);
        sp.edit().putString(KEY_URL, u).apply();
        rememberServer(u);
    }

    public boolean ttsEnabled() {
        return sp.getBoolean(KEY_TTS, true);
    }

    public void setTtsEnabled(boolean v) {
        sp.edit().putBoolean(KEY_TTS, v).apply();
    }

    public boolean autoSpeak() {
        return sp.getBoolean(KEY_AUTO_SPEAK, true);
    }

    public void setAutoSpeak(boolean v) {
        sp.edit().putBoolean(KEY_AUTO_SPEAK, v).apply();
    }

    public boolean keepAwake() {
        return sp.getBoolean(KEY_KEEP_AWAKE, false);
    }

    public void setKeepAwake(boolean v) {
        sp.edit().putBoolean(KEY_KEEP_AWAKE, v).apply();
    }

    public static final String[] THEMES = {"mk7", "mklv", "crimson", "emerald", "arctic", "violet"};

    /** Live HUD theme: 6 MCU palettes matching ui/hud.css. */
    public String theme() {
        String t = sp.getString(KEY_THEME, "mk7");
        for (String cand : THEMES) if (cand.equals(t)) return t;
        return "mk7";
    }

    public String nextTheme() {
        String cur = theme();
        for (int i = 0; i < THEMES.length; i++) {
            if (THEMES[i].equals(cur)) return THEMES[(i + 1) % THEMES.length];
        }
        return THEMES[0];
    }

    public void setTheme(String theme) {
        for (String cand : THEMES) {
            if (cand.equals(theme)) {
                sp.edit().putString(KEY_THEME, cand).apply();
                return;
            }
        }
    }

    public boolean focusMode() {
        return sp.getBoolean(KEY_FOCUS, false);
    }

    public void setFocusMode(boolean v) {
        sp.edit().putBoolean(KEY_FOCUS, v).apply();
    }

    public String userName() {
        String n = sp.getString(KEY_USER, "Sajat Hossain");
        return n == null || n.trim().length() == 0 ? "Sajat Hossain" : n.trim();
    }

    public void setUserName(String name) {
        sp.edit().putString(KEY_USER, name == null ? "Sajat Hossain" : name.trim()).apply();
    }

    public String ttsLanguage() {
        return "bn-IN".equals(sp.getString(KEY_LANG, "en-GB")) ? "bn-IN" : "en-GB";
    }

    public String nextTtsLanguage() {
        return "en-GB".equals(ttsLanguage()) ? "bn-IN" : "en-GB";
    }

    public void setTtsLanguage(String tag) {
        sp.edit().putString(KEY_LANG, "bn-IN".equals(tag) ? "bn-IN" : "en-GB").apply();
    }

    public String lastHealthJson() {
        return sp.getString(KEY_LAST_HEALTH, "");
    }

    public String lastStatusLine() {
        return sp.getString(KEY_LAST_STATUS, "no health check yet");
    }

    public long lastOkMs() {
        return sp.getLong(KEY_LAST_OK_MS, 0L);
    }

    public String lastError() {
        return sp.getString(KEY_LAST_ERR, "");
    }

    public void recordHealth(boolean ok, String summary, long latencyMs) {
        String line = (ok ? "Connection OK" : "Connection failed")
            + " · " + latencyMs + " ms · " + timeNow() + " · " + summary;
        SharedPreferences.Editor e = sp.edit().putString(KEY_LAST_STATUS, line);
        if (ok) {
            e.putLong(KEY_LAST_OK_MS, System.currentTimeMillis());
            e.putString(KEY_LAST_ERR, "");
        } else {
            e.putString(KEY_LAST_ERR, summary);
        }
        e.apply();
        recordConnEvent(ok ? "OK" : "FAIL", summary + " (" + latencyMs + " ms)");
    }

    public void saveHealthJson(String json) {
        if (json != null) {
            String trimmed = json.length() > 32768 ? json.substring(0, 32768) : json;
            sp.edit().putString(KEY_LAST_HEALTH, trimmed).apply();
        }
    }

    public void recordConnEvent(String kind, String detail) {
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY_CONN_HIST, "[]"));
            JSONArray next = new JSONArray();
            int start = Math.max(0, arr.length() - 39);
            for (int i = start; i < arr.length(); i++) {
                next.put(arr.get(i));
            }
            JSONObject ev = new JSONObject();
            ev.put("at", System.currentTimeMillis());
            ev.put("time", timeNow());
            ev.put("kind", kind);
            ev.put("detail", detail == null ? "" : detail.substring(0, Math.min(240, detail.length())));
            next.put(ev);
            sp.edit().putString(KEY_CONN_HIST, next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public String connHistoryJson() {
        return sp.getString(KEY_CONN_HIST, "[]");
    }

    public void clearConnHistory() {
        sp.edit().putString(KEY_CONN_HIST, "[]").apply();
    }

    public String savedServersJson() {
        return sp.getString(KEY_SAVED, "[]");
    }

    public void rememberServer(String url) {
        try {
            String u = normalizeUrl(url);
            JSONArray old = new JSONArray(sp.getString(KEY_SAVED, "[]"));
            JSONArray next = new JSONArray();
            next.put(u);
            for (int i = 0; i < old.length() && next.length() < 16; i++) {
                String item = old.optString(i, "");
                if (item.length() > 0 && !u.equals(normalizeUrl(item))) {
                    next.put(normalizeUrl(item));
                }
            }
            sp.edit().putString(KEY_SAVED, next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public String urlPath(String path) {
        String base = url();
        if (path == null || path.length() == 0) return base;
        if (path.startsWith("http://") || path.startsWith("https://")) return path;
        String rel = path.startsWith("/") ? path.substring(1) : path;
        return base + rel;
    }

    private static String timeNow() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }
}
