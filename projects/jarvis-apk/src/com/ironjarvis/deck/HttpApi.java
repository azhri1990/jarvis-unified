package com.ironjarvis.deck;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Blocking loopback/LAN HTTP client. Callers must invoke from a background thread. */
public final class HttpApi {
    private static final int MAX_READ = 512 * 1024;

    public static final class Result {
        public final int code;
        public final String body;
        public final String error;
        public final long ms;

        Result(int code, String body, String error, long ms) {
            this.code = code;
            this.body = body == null ? "" : body;
            this.error = error;
            this.ms = ms;
        }

        public boolean ok() {
            return error == null && code >= 200 && code < 300;
        }

        public String summary() {
            if (error != null) return error;
            return "HTTP " + code;
        }
    }

    public static String encode(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    public static Result get(String baseUrl, String pathAndQuery, int timeoutMs) {
        String base = Prefs.normalizeUrl(baseUrl);
        String rel = pathAndQuery == null ? "" : pathAndQuery;
        if (rel.startsWith("/")) rel = rel.substring(1);
        return execute("GET", base + rel, null, null, null, timeoutMs, timeoutMs + 2000);
    }

    public static Result executeDelete(String baseUrl, String pathAndQuery, int timeoutMs) {
        String base = Prefs.normalizeUrl(baseUrl);
        String rel = pathAndQuery == null ? "" : pathAndQuery;
        if (rel.startsWith("/")) rel = rel.substring(1);
        return execute("DELETE", base + rel, null, null, null, timeoutMs, timeoutMs + 2000);
    }

    public interface StreamCallback {
        void onEvent(String event, String data);
    }

    /** POST JSON and parse an SSE text/event-stream line by line. */
    public static Result streamPost(String baseUrl, String pathAndQuery, String json,
                                    StreamCallback cb, int connectMs, int readMs) {
        String base = Prefs.normalizeUrl(baseUrl);
        String rel = pathAndQuery == null ? "" : pathAndQuery;
        if (rel.startsWith("/")) rel = rel.substring(1);
        byte[] payload = (json == null ? "{}" : json).getBytes(StandardCharsets.UTF_8);
        long t0 = System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(base + rel).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(Math.max(1000, connectMs));
            conn.setReadTimeout(Math.max(1000, readMs));
            conn.setUseCaches(false);
            conn.setDoOutput(true);
            conn.setRequestProperty("Accept", "text/event-stream");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Connection", "close");
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            try { os.write(payload); os.flush(); } finally { try { os.close(); } catch (IOException ignored) {} }
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder raw = new StringBuilder();
            String event = "message";
            BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("event: ")) {
                    event = line.substring(7).trim();
                } else if (line.startsWith("data: ")) {
                    String data = line.substring(6);
                    raw.append(data);
                    if (cb != null) cb.onEvent(event, data);
                } else if (line.length() == 0) {
                    event = "message";
                }
            }
            return new Result(code, raw.toString(), null, System.currentTimeMillis() - t0);
        } catch (Exception e) {
            return new Result(0, "", e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()),
                System.currentTimeMillis() - t0);
        } finally {
            if (conn != null) { try { conn.disconnect(); } catch (Exception ignored) {} }
        }
    }

    public static Result postJson(String baseUrl, String pathAndQuery, String json, int timeoutMs) {
        String base = Prefs.normalizeUrl(baseUrl);
        String rel = pathAndQuery == null ? "" : pathAndQuery;
        if (rel.startsWith("/")) rel = rel.substring(1);
        byte[] payload = (json == null ? "{}" : json).getBytes(StandardCharsets.UTF_8);
        return execute("POST", base + rel, payload, "application/json; charset=utf-8", null, timeoutMs, timeoutMs);
    }

    public static Result postAudio(String baseUrl, String path, byte[] audio, String filename, String language, int timeoutMs) {
        String base = Prefs.normalizeUrl(baseUrl);
        String rel = path.startsWith("/") ? path.substring(1) : path;
        String q = "filename=" + encode(filename) + "&language=" + encode(language);
        byte[] payload = audio == null ? new byte[0] : audio;
        return execute("POST", base + rel + "?" + q, payload, "audio/wav", filename, timeoutMs, timeoutMs);
    }

    private static Result execute(String method, String urlStr, byte[] body, String contentType,
                                  String audioFilename, int connectMs, int readMs) {
        long t0 = System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(Math.max(1000, connectMs));
            conn.setReadTimeout(Math.max(1000, readMs));
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Connection", "close");
            conn.setRequestProperty("User-Agent", "JARVIS-Deck/1.0 (Android)");
            if (body != null) {
                conn.setDoOutput(true);
                if (contentType != null) conn.setRequestProperty("Content-Type", contentType);
                if (audioFilename != null) conn.setRequestProperty("X-Audio-Filename", audioFilename);
                if (urlStr.contains("/api/voice/")) conn.setRequestProperty("X-Language", "en");
                conn.setFixedLengthStreamingMode(body.length);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(body);
                    os.flush();
                } finally {
                    try { os.close(); } catch (IOException ignored) {}
                }
            }
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = readBounded(is);
            long ms = System.currentTimeMillis() - t0;
            return new Result(code, text, null, ms);
        } catch (Exception e) {
            long ms = System.currentTimeMillis() - t0;
            String msg = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
            return new Result(0, "", msg, ms);
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) {}
            }
        }
    }

    private static String readBounded(InputStream is) throws IOException {
        if (is == null) return "";
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            int n;
            while ((n = is.read(chunk)) != -1) {
                if (total + n > MAX_READ) {
                    buf.write(chunk, 0, Math.max(0, MAX_READ - total));
                    break;
                }
                buf.write(chunk, 0, n);
                total += n;
            }
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { is.close(); } catch (IOException ignored) {}
        }
    }
}
