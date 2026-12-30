package com.ironjarvis.deck;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.view.Display;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

/**
 * Honest on-device telemetry and capability verdicts (no frame synthesis, no inflation).
 * CPU load is read from world-readable /proc/stat deltas; no root, no Wireless Debugging.
 */
public final class DeviceReport {
    private final Context ctx;
    private float refreshHz = 0f;
    private long lastCpuTotal = -1L;
    private long lastCpuIdle = -1L;
    private float cpuPct = -1f;
    private float tempC = -1f;

    public DeviceReport(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        sampleBattery();
        try {
            WindowManager wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
            Display d = wm == null ? null : wm.getDefaultDisplay();
            if (d != null) refreshHz = d.getRefreshRate();
        } catch (Exception ignored) {
        }
    }

    public float getRefreshHz() {
        return refreshHz;
    }

    public void sampleCpu() {
        sampleBattery();
        long[] cur = readCpuJiffies();
        if (cur != null && lastCpuTotal > 0) {
            long dTot = cur[0] - lastCpuTotal;
            long dIdle = cur[1] - lastCpuIdle;
            if (dTot > 0) cpuPct = Math.max(0f, Math.min(100f, 100f * (1f - (float) dIdle / dTot)));
        }
        if (cur != null) {
            lastCpuTotal = cur[0];
            lastCpuIdle = cur[1];
        }
    }

    public String toJson(String version, boolean online, long latencyMs, String mcuState,
                         boolean focusMode, float orbFps, boolean hexReady, boolean ttsReady) {
        try {
            JSONObject o = new JSONObject();
            o.put("app", "com.ironjarvis.deck");
            o.put("version", version);
            o.put("mcu_state", mcuState);
            o.put("focus_mode", focusMode);
            o.put("server_online", online);
            o.put("server_latency_ms", latencyMs);
            o.put("display_hz", Math.round(refreshHz));
            o.put("orb_fps", Math.round(orbFps));
            o.put("cpu_pct", cpuPct >= 0 ? Math.round(cpuPct * 10) / 10f : JSONObject.NULL);
            o.put("battery_pct", batteryPct());
            o.put("temp_c", batteryTempC());
            o.put("ram_free_mb", ramFreeMb());
            o.put("ram_total_mb", ramTotalMb());
            o.put("heap_used_kb", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024L);
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("device", Build.MANUFACTURER + " " + Build.MODEL);
            o.put("arch", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown");
            o.put("policy", "in-app only · no system overlay · no frame synthesis · no game patching · no background force-stop");
            o.put("verdicts", verdicts(hexReady, ttsReady, online));
            return o.toString(2);
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    public String summary(float orbFps) {
        String cpu = cpuPct >= 0 ? String.format(Locale.US, "%.0f%%", cpuPct) : "n/a";
        String temp = batteryTempC() >= 0 ? String.format(Locale.US, "%.1f°C", batteryTempC()) : "n/a";
        return String.format(Locale.US,
            "DISPLAY %s Hz · ORB %s fps · CPU %s\nBATT %s%% · TEMP %s · RAM %s / %s MB free\n"
            + "No frame synthesis · no system overlay · no game patching",
            Math.round(refreshHz), Math.round(orbFps), cpu, batteryPct(), temp,
            ramFreeMb(), ramTotalMb());
    }

    private JSONArray verdicts(boolean hexReady, boolean ttsReady, boolean online) throws Exception {
        JSONArray arr = new JSONArray();
        arr.put(verdict("Hex local STT", hexReady ? "Guaranteed" : "Blocked",
            hexReady ? "Parakeet Unified English ready" : "Hex binary or model missing"));
        arr.put(verdict("British TTS", ttsReady ? "Guaranteed" : "Supported",
            ttsReady ? "Locale.UK engine initialised" : "Engine still warming up"));
        arr.put(verdict("HUD WebView", Build.VERSION.SDK_INT >= 26 ? "Guaranteed" : "Blocked",
            "hardware-accelerated, lazy-created, non-reloading"));
        arr.put(verdict("Loopback HUD", online ? "Guaranteed" : "Blocked",
            online ? "127.0.0.1:8099 reachable" : "server unreachable — run Fix conn"));
        arr.put(verdict("Focus / Command Dock", "Supported",
            "in-app Edge Beacon only; zero SYSTEM_ALERT_WINDOW, zero ADB/Wireless Debugging"));
        return arr;
    }

    private JSONObject verdict(String name, String verdict, String detail) throws Exception {
        JSONObject o = new JSONObject();
        o.put("feature", name);
        o.put("verdict", verdict);
        o.put("detail", detail);
        return o;
    }

    private int batteryPct() {
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            return bm == null ? -1 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        } catch (Exception e) {
            return -1;
        }
    }

    private void sampleBattery() {
        try {
            Intent sticky = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky != null) tempC = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) / 10f;
        } catch (Exception ignored) {
        }
    }

    private float batteryTempC() {
        return tempC;
    }

    private long ramFreeMb() {
        ActivityManager.MemoryInfo mi = memoryInfo();
        return mi == null ? -1L : mi.availMem / (1024L * 1024L);
    }

    private long ramTotalMb() {
        ActivityManager.MemoryInfo mi = memoryInfo();
        return mi == null ? -1L : mi.totalMem / (1024L * 1024L);
    }

    private ActivityManager.MemoryInfo memoryInfo() {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return null;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi;
        } catch (Exception e) {
            return null;
        }
    }

    private static long[] readCpuJiffies() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/stat"))) {
            String line = r.readLine();
            if (line == null || !line.startsWith("cpu ")) return null;
            String[] parts = line.trim().split("\\s+");
            long total = 0;
            for (int i = 1; i < Math.min(parts.length, 9); i++) total += Long.parseLong(parts[i]);
            long idle = Long.parseLong(parts[4]) + (parts.length > 5 ? Long.parseLong(parts[5]) : 0);
            return new long[]{total, idle};
        } catch (Exception e) {
            return null;
        }
    }
}
