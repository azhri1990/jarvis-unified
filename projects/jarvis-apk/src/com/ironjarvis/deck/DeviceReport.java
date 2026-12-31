package com.ironjarvis.deck;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.telephony.TelephonyManager;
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
        try { sampleBattery(); } catch (Exception ignored) {}
        long[] cur = readCpuJiffies();
        if (cur != null && lastCpuTotal > 0) {
            long dTot = cur[0] - lastCpuTotal;
            long dIdle = cur[1] - lastCpuIdle;
            if (dTot > 0) {
                float pct = 100f * (1f - (float) dIdle / dTot);
                if (Float.isFinite(pct)) cpuPct = Math.max(0f, Math.min(100f, pct));
            }
        }
        if (cur != null) {
            lastCpuTotal = cur[0];
            lastCpuIdle = cur[1];
        }
        if (!(cpuPct >= 0f)) {
            try (BufferedReader r = new BufferedReader(new FileReader("/proc/loadavg"))) {
                String[] p = r.readLine().trim().split("\\s+");
                int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
                float loadPct = 100f * Float.parseFloat(p[0]) / cores;
                if (Float.isFinite(loadPct)) cpuPct = Math.max(0f, Math.min(100f, loadPct));
            } catch (Exception ignored) {
            }
        }
        if (!(cpuPct >= 0f)) {
            try {
                Object load = Class.forName("android.system.Os")
                    .getMethod("getloadavg").invoke(null);
                if (load instanceof double[]) {
                    double[] arr = (double[]) load;
                    int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
                    float loadPct = (float) (100.0 * arr[0] / cores);
                    if (Float.isFinite(loadPct)) cpuPct = Math.max(0f, Math.min(100f, loadPct));
                }
            } catch (Exception ignored) {
            }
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
            o.put("cpu_pct", cpuPct >= 0f && Float.isFinite(cpuPct) ? Math.round(cpuPct * 10) / 10f : JSONObject.NULL);
            o.put("cpu_cores", Runtime.getRuntime().availableProcessors());
            o.put("cpu_mhz", cpuMhz());
            o.put("cpu_arch", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : Build.CPU_ABI);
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

    /** Compact home-tab device telemetry: counts and levels only, never message/call content. */
    public String telemetryJson() {
        try {
            sampleCpu();
            JSONObject o = new JSONObject();
            o.put("call_state", callState());
            o.put("call_active", "OFFHOOK".equals(callState()) || "RINGING".equals(callState()));
            o.put("message_notifications", JarvisNotificationCounter.messageCount());
            o.put("notification_count", JarvisNotificationCounter.totalCount());
            o.put("notification_access", JarvisNotificationCounter.isAccessGranted(ctx));
            o.put("notification_listener_bound", JarvisNotificationCounter.isBound());
            o.put("battery_pct", batteryPct());
            o.put("battery_charging", charging());
            o.put("cpu_pct", cpuPct >= 0f && Float.isFinite(cpuPct) ? Math.round(cpuPct * 10) / 10f : JSONObject.NULL);
            o.put("ram_free_mb", ramFreeMb());
            o.put("ram_total_mb", ramTotalMb());
            o.put("ram_used_mb", ramTotalMb() >= 0 && ramFreeMb() >= 0 ? ramTotalMb() - ramFreeMb() : -1L);
            o.put("gpu_busy_pct", gpuBusyPct());
            o.put("gpu_name", gpuName());
            o.put("heap_used_mb", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L));
            o.put("heap_max_mb", Runtime.getRuntime().maxMemory() / (1024L * 1024L));
            long[] storage = storageMb();
            o.put("storage_free_mb", storage[0]);
            o.put("storage_total_mb", storage[1]);
            o.put("privacy", "counts and levels only · no call numbers, notification bodies, or message text");
            return o.toString();
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    private String callState() {
        try {
            TelephonyManager tm = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) return "n/a";
            switch (tm.getCallState()) {
                case TelephonyManager.CALL_STATE_RINGING: return "RINGING";
                case TelephonyManager.CALL_STATE_OFFHOOK: return "IN CALL";
                default: return "IDLE";
            }
        } catch (Exception e) {
            return "n/a";
        }
    }

    private boolean charging() {
        try {
            Intent sticky = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky == null) return false;
            int status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            return status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        } catch (Exception e) {
            return false;
        }
    }

    /** Live CPU clock in MHz from world-readable sysfs; -1 when unavailable. */
    private int cpuMhz() {
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"))) {
            String line = r.readLine();
            if (line != null) return (int) (Long.parseLong(line.trim()) / 1000L);
        } catch (Exception ignored) {
        }
        return -1;
    }

    /** Qualcomm KGSL GPU busy percentage when world-readable; null otherwise (honest, no synthesis). */
    private Object gpuBusyPct() {
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/class/kgsl/kgsl-3d0/gpubusy"))) {
            String line = r.readLine();
            if (line == null) return JSONObject.NULL;
            String[] p = line.trim().split("\\s+");
            if (p.length < 2) return JSONObject.NULL;
            double busy = Double.parseDouble(p[0]), total = Double.parseDouble(p[1]);
            if (total <= 0) return JSONObject.NULL;
            return Math.round(100d * busy / total * 10d) / 10d;
        } catch (Exception e) {
            return JSONObject.NULL;
        }
    }

    private String gpuName() {
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/class/kgsl/kgsl-3d0/gpu_model"))) {
            String line = r.readLine();
            if (line != null && line.trim().length() > 0) return line.trim();
        } catch (Exception ignored) {
        }
        String hw = Build.HARDWARE;
        return hw == null || hw.length() == 0 ? "n/a" : hw;
    }

    private long[] storageMb() {
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
            long block = sf.getBlockSizeLong(), avail = sf.getAvailableBlocksLong(), total = sf.getBlockCountLong();
            return new long[]{(avail * block) / (1024L * 1024L), (total * block) / (1024L * 1024L)};
        } catch (Exception e) {
            return new long[]{-1L, -1L};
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
