package com.ironjarvis.deck;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AudioRecord PCM16 mono WAV capture with adaptive voice-activity auto-stop.
 * Emits 16-bit RIFF/WAVE directly so Hex STT decodes without external codecs.
 */
public final class VoiceRecorder {
    public interface Listener {
        void onRecordingState(boolean recording);
        void onAudioLevel(float normalizedLevel);
        void onAudioReady(byte[] wavBytes, int sampleRate, long durationMs, boolean autoStopped);
        void onAudioCancelled();
        void onAudioError(String message);
    }

    private static final int SAMPLE_RATE_PRIMARY = 16000;
    private static final long MAX_DURATION_MS = 30000L;
    private static final long SILENCE_AFTER_SPEECH_MS = 1350L;
    private static final long MIN_DURATION_MS = 650L;
    private static final long WARMUP_MS = 320L;
    private static final long NO_SPEECH_TIMEOUT_MS = 7000L;
    private static final int MAX_RAW_BYTES = 8 * 1024 * 1024;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean stopFlag = new AtomicBoolean(false);
    private final AtomicBoolean cancelFlag = new AtomicBoolean(false);
    private final AtomicBoolean finished = new AtomicBoolean(false);

    private Thread worker;
    private AudioRecord recorder;
    private volatile boolean running = false;

    public boolean isRecording() {
        return running;
    }

    public synchronized void start(Listener listener) {
        if (running) return;
        stopFlag.set(false);
        cancelFlag.set(false);
        finished.set(false);
        running = true;
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                recordLoop(listener);
            }
        }, "jarvis-audio-record");
        worker.start();
    }

    public void stop() {
        stopFlag.set(true);
    }

    public void cancel() {
        cancelFlag.set(true);
        stopFlag.set(true);
    }

    public synchronized void release() {
        cancel();
        if (worker != null) {
            try { worker.join(1500); } catch (InterruptedException ignored) {}
        }
        safeReleaseRecorder();
        running = false;
    }

    private void recordLoop(Listener listener) {
        AudioRecord ar = null;
        try {
            int rate = chooseSampleRate();
            int minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = rate;
            int bufBytes = Math.max(minBuf * 2, rate);
            try {
                ar = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            } catch (IllegalArgumentException iae) {
                ar = new AudioRecord(MediaRecorder.AudioSource.MIC, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            }
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("Microphone AudioRecord failed to initialize");
            }
            recorder = ar;
            ar.startRecording();

            ByteArrayOutputStream pcm = new ByteArrayOutputStream();
            int chunkSamples = Math.max(256, rate / 10); // ~100 ms frames
            short[] samples = new short[chunkSamples];
            byte[] raw = new byte[chunkSamples * 2];

            long startMs = System.currentTimeMillis();
            long lastSpeechMs = startMs;
            double noiseSum = 0;
            int noiseCount = 0;
            double threshold = 260.0;
            long lastLevelMs = 0L;
            boolean speechSeen = false;
            boolean autoStopped = false;

            postState(listener, true);

            while (!stopFlag.get()) {
                int read = ar.read(samples, 0, samples.length);
                if (read <= 0) continue;

                long sumSq = 0;
                for (int i = 0; i < read; i++) {
                    short v = samples[i];
                    sumSq += (long) v * v;
                    raw[i * 2] = (byte) (v & 0xff);
                    raw[i * 2 + 1] = (byte) ((v >> 8) & 0xff);
                }
                double rms = Math.sqrt((double) sumSq / Math.max(1, read));
                pcm.write(raw, 0, read * 2);

                long now = System.currentTimeMillis();
                long elapsed = now - startMs;

                if (elapsed < WARMUP_MS) {
                    noiseSum += rms;
                    noiseCount++;
                    double avgFloor = noiseSum / Math.max(1, noiseCount);
                    threshold = Math.max(avgFloor * 3.2, 240.0);
                } else if (!speechSeen) {
                    // Slowly track ambient floor while quiet (never upward fast during speech).
                    if (rms < threshold) {
                        threshold = threshold * 0.97 + (rms * 3.0) * 0.03;
                        threshold = Math.max(200.0, Math.min(900.0, threshold));
                    }
                }

                if (elapsed > WARMUP_MS && rms > threshold) {
                    speechSeen = true;
                    lastSpeechMs = now;
                }

                if (now - lastLevelMs >= 70L) {
                    lastLevelMs = now;
                    final float norm = (float) Math.max(0.0, Math.min(1.0, (rms - 80.0) / 2600.0));
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (running) listener.onAudioLevel(norm);
                        }
                    });
                }

                if (elapsed >= MAX_DURATION_MS) {
                    autoStopped = true;
                    break;
                }
                if (speechSeen && elapsed >= MIN_DURATION_MS && (now - lastSpeechMs) >= SILENCE_AFTER_SPEECH_MS) {
                    autoStopped = true;
                    break;
                }
                if (!speechSeen && elapsed >= NO_SPEECH_TIMEOUT_MS) {
                    autoStopped = true;
                    break;
                }
                if (pcm.size() >= MAX_RAW_BYTES) {
                    autoStopped = true;
                    break;
                }
            }

            long dur = System.currentTimeMillis() - startMs;
            byte[] pcmBytes = pcm.toByteArray();
            safeStopAndRelease(ar);
            recorder = null;
            running = false;

            if (cancelFlag.get()) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        postState(listener, false);
                        listener.onAudioCancelled();
                    }
                });
            } else if (finished.compareAndSet(false, true)) {
                byte[] wav = buildWav(pcmBytes, rate);
                final boolean autoF = autoStopped;
                final long durF = dur;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        postState(listener, false);
                        listener.onAudioReady(wav, rate, durF, autoF);
                    }
                });
            }
        } catch (final Exception e) {
            running = false;
            safeStopAndRelease(ar);
            recorder = null;
            final String msg = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
            main.post(new Runnable() {
                @Override
                public void run() {
                    postState(listener, false);
                    listener.onAudioError(msg);
                }
            });
        }
    }

    private static int chooseSampleRate() {
        int[] candidates = {SAMPLE_RATE_PRIMARY, 44100, 48000};
        for (int r : candidates) {
            int min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min > 0) return r;
        }
        return SAMPLE_RATE_PRIMARY;
    }

    private synchronized void safeStopAndRelease(AudioRecord ar) {
        if (ar == null) return;
        try { ar.stop(); } catch (Exception ignored) {}
        try { ar.release(); } catch (Exception ignored) {}
    }

    private synchronized void safeReleaseRecorder() {
        safeStopAndRelease(recorder);
        recorder = null;
    }

    private void postState(final Listener listener, final boolean rec) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener.onRecordingState(rec);
        } else {
            main.post(new Runnable() {
                @Override
                public void run() {
                    listener.onRecordingState(rec);
                }
            });
        }
    }

    private static byte[] buildWav(byte[] pcm, int sampleRate) {
        byte[] out = new byte[44 + pcm.length];
        writeAscii(out, 0, "RIFF");
        writeIntLE(out, 4, 36 + pcm.length);
        writeAscii(out, 8, "WAVE");
        writeAscii(out, 12, "fmt ");
        writeIntLE(out, 16, 16);            // PCM fmt chunk size
        writeShortLE(out, 20, 1);           // PCM format tag
        writeShortLE(out, 22, 1);           // mono channels
        writeIntLE(out, 24, sampleRate);
        writeIntLE(out, 28, sampleRate * 2);// byte rate (16-bit mono)
        writeShortLE(out, 32, 2);           // block align
        writeShortLE(out, 34, 16);          // bits per sample
        writeAscii(out, 36, "data");
        writeIntLE(out, 40, pcm.length);
        System.arraycopy(pcm, 0, out, 44, pcm.length);
        return out;
    }

    private static void writeAscii(byte[] dst, int off, String s) {
        for (int i = 0; i < s.length(); i++) dst[off + i] = (byte) s.charAt(i);
    }

    private static void writeIntLE(byte[] dst, int off, int v) {
        dst[off] = (byte) (v & 0xff);
        dst[off + 1] = (byte) ((v >> 8) & 0xff);
        dst[off + 2] = (byte) ((v >> 16) & 0xff);
        dst[off + 3] = (byte) ((v >> 24) & 0xff);
    }

    private static void writeShortLE(byte[] dst, int off, int v) {
        dst[off] = (byte) (v & 0xff);
        dst[off + 1] = (byte) ((v >> 8) & 0xff);
    }
}
