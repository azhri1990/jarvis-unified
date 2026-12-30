package com.ironjarvis.deck;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** British JARVIS TextToSpeech wrapper: offline en-GB voice preferred, sentence chunking, clean text. */
public final class TtsEngine {
    public interface Listener {
        void onTtsSpeaking(boolean speaking);
    }

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AtomicLong utterSeq = new AtomicLong(0);
    private TextToSpeech tts;
    private boolean ready = false;
    private volatile String voiceSummary = "initializing";
    private String langTag = "en-GB";
    private volatile String lastUtterance = "";
    private float rate = 1.0f;
    private Listener listener;

    public TtsEngine(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
        init();
    }

    private void init() {
        try {
            tts = new TextToSpeech(ctx, status -> {
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    voiceSummary = "TTS unavailable";
                    ready = false;
                    return;
                }
                int lr = tts.setLanguage("bn-IN".equals(langTag) ? new Locale("bn", "IN") : Locale.UK);
                if (lr == TextToSpeech.LANG_MISSING_DATA || lr == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.ENGLISH);
                }
                tts.setPitch(0.92f);
                tts.setSpeechRate(rate);
                pickVoice();
                ready = true;
            });
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    emit(true);
                }

                @Override
                public void onDone(String utteranceId) {
                    if (utteranceId != null && utteranceId.equals(lastUtterance)) {
                        emit(false);
                    }
                }

                @Override
                @SuppressWarnings("deprecation")
                public void onError(String utteranceId) {
                    if (utteranceId == null || utteranceId.equals(lastUtterance)) {
                        emit(false);
                    }
                }
            });
        } catch (Exception e) {
            voiceSummary = "TTS error";
            ready = false;
        }
    }

    private void pickVoice() {
        if (tts == null) return;
        try {
            Voice bestOfflineGb = null;
            Voice bestAnyGb = null;
            for (Voice v : tts.getVoices()) {
                if (v == null || v.getLocale() == null) continue;
                Locale loc = v.getLocale();
                boolean gb = "bn-IN".equals(langTag)
                    ? "bn".equals(loc.getLanguage())
                    : ("en".equals(loc.getLanguage()) && "GB".equalsIgnoreCase(loc.getCountry()));
                if (!gb) continue;
                if (bestAnyGb == null || v.getQuality() > bestAnyGb.getQuality()) bestAnyGb = v;
                if (!v.isNetworkConnectionRequired()) {
                    if (bestOfflineGb == null || v.getQuality() > bestOfflineGb.getQuality()) bestOfflineGb = v;
                }
            }
            Voice chosen = bestOfflineGb != null ? bestOfflineGb : bestAnyGb;
            if (chosen != null) {
                tts.setVoice(chosen);
                voiceSummary = chosen.getLocale().toLanguageTag() + " · " + chosen.getName()
                    + (chosen.isNetworkConnectionRequired() ? " (network)" : " (on-device)");
            } else {
                voiceSummary = "en-GB (default locale)";
            }
        } catch (Exception e) {
            voiceSummary = "en-GB (default)";
        }
    }

    public boolean isReady() {
        return ready;
    }

    public String getVoiceSummary() {
        return voiceSummary;
    }

    public void setLanguage(String tag) {
        if (tag == null) return;
        langTag = "bn-IN".equals(tag) ? "bn-IN" : "en-GB";
        if (tts == null || !ready) return;
        Locale loc = "bn-IN".equals(langTag) ? new Locale("bn", "IN") : Locale.UK;
        int res = tts.setLanguage(loc);
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.ENGLISH);
        }
        pickVoice();
    }

    public void setRate(float r) {
        rate = Math.max(0.6f, Math.min(1.5f, r));
        if (tts != null && ready) tts.setSpeechRate(rate);
    }

    public void speak(String text, float rateOverride) {
        if (text == null || text.trim().length() == 0) return;
        final String clean = cleanForSpeech(text);
        if (clean.length() == 0) return;
        final float r = rateOverride > 0f ? Math.max(0.6f, Math.min(1.6f, rateOverride)) : rate;
        ui.post(() -> {
            if (!ready || tts == null) {
                emit(false);
                return;
            }
            tts.setSpeechRate(r);
            List<String> chunks = chunkText(clean, 3200);
            if (chunks.isEmpty()) {
                emit(false);
                return;
            }
            String lastId = "jarvis-" + utterSeq.incrementAndGet() + "-" + (chunks.size() - 1);
            lastUtterance = lastId;
            Bundle params = new Bundle();
            for (int i = 0; i < chunks.size(); i++) {
                String id = "jarvis-" + utterSeq.get() + "-" + i;
                tts.speak(chunks.get(i), i == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, params, id);
            }
        });
    }

    public void stop() {
        lastUtterance = "";
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) {}
        }
        emit(false);
    }

    public void shutdown() {
        lastUtterance = "";
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {}
        }
        tts = null;
        ready = false;
    }

    private void emit(final boolean speaking) {
        ui.post(() -> {
            if (listener != null) listener.onTtsSpeaking(speaking);
        });
    }

    public static String cleanForSpeech(String raw) {
        String s = raw;
        s = s.replaceAll("```[\\s\\S]*?```", " code block omitted. ");
        s = s.replaceAll("https?://\\S+", "link");
        s = s.replaceAll("[`*_#>|]", "");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.length() > 12000) s = s.substring(0, 12000);
        return s;
    }

    private static List<String> chunkText(String text, int maxLen) {
        List<String> out = new ArrayList<>();
        String rest = text;
        while (rest.length() > maxLen) {
            int cut = maxLen;
            int p = rest.lastIndexOf(". ", maxLen);
            if (p < maxLen / 2) p = rest.lastIndexOf("! ", maxLen);
            if (p < maxLen / 2) p = rest.lastIndexOf("? ", maxLen);
            if (p < maxLen / 2) p = rest.lastIndexOf(", ", maxLen);
            if (p < maxLen / 2) p = rest.lastIndexOf(' ', maxLen);
            if (p > 0) cut = p + 1;
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (rest.length() > 0) out.add(rest);
        return out;
    }
}
