package com.ironjarvis.deck;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MCU-style deterministic finite state machine and telemetry core.
 * Single owner of device state: legal transitions only, watchdog timers, bounded trace.
 * All callbacks are delivered on the main looper; all mutation is synchronized.
 */
public final class JarvisFsm {
    public enum State { BOOT, IDLE, LISTENING, TRANSCRIBING, THINKING, SPEAKING, OFFLINE, FAULT }
    public enum Event {
        BOOT_OK, SERVER_ONLINE, SERVER_OFFLINE, MIC_START, MIC_AUDIO, MIC_CANCEL,
        STT_DONE, STT_FAIL, CHAT_SEND, TTS_START, TTS_DONE, WATCHDOG, RESET, FAULT
    }

    public static final class Snapshot {
        public final State state;
        public final String detail;
        public final long stateSinceMs;
        public final int transitions;
        public final Event lastEvent;
        public final boolean online;
        public final String trace;

        Snapshot(State state, String detail, long stateSinceMs, int transitions,
                 Event lastEvent, boolean online, String trace) {
            this.state = state;
            this.detail = detail;
            this.stateSinceMs = stateSinceMs;
            this.transitions = transitions;
            this.lastEvent = lastEvent;
            this.online = online;
            this.trace = trace;
        }

        public String mode() {
            return state.name().toLowerCase(Locale.US);
        }
    }

    public static final class Telemetry {
        public final long uptimeMs;
        public final long heapKb;
        public final int transitions;
        public final int events;
        public final int watchdogResets;
        public final long lastLatencyMs;
        public final int pollCount;
        public final State state;
        public final boolean online;

        Telemetry(long uptimeMs, long heapKb, int transitions, int events, int watchdogResets,
                  long lastLatencyMs, int pollCount, State state, boolean online) {
            this.uptimeMs = uptimeMs;
            this.heapKb = heapKb;
            this.transitions = transitions;
            this.events = events;
            this.watchdogResets = watchdogResets;
            this.lastLatencyMs = lastLatencyMs;
            this.pollCount = pollCount;
            this.state = state;
            this.online = online;
        }

        public String toJson(String version) {
            return String.format(Locale.US,
                "{\"core\":\"mcu-fsm/1\",\"version\":\"%s\",\"state\":\"%s\",\"online\":%s,"
                + "\"uptime_ms\":%d,\"heap_kb\":%d,\"transitions\":%d,\"events\":%d,"
                + "\"watchdog_resets\":%d,\"last_latency_ms\":%d,\"polls\":%d}",
                version, state, online, uptimeMs, heapKb, transitions, events,
                watchdogResets, lastLatencyMs, pollCount);
        }
    }

    public interface Listener {
        void onState(Snapshot snapshot);
        void onFault(String reason);
    }

    private static final int MAX_TRACE = 100;
    private static final Map<State, EnumSet<State>> LEGAL = new EnumMap<>(State.class);

    static {
        LEGAL.put(State.BOOT, EnumSet.of(State.IDLE, State.OFFLINE, State.FAULT));
        LEGAL.put(State.IDLE, EnumSet.of(State.LISTENING, State.THINKING, State.SPEAKING, State.OFFLINE, State.FAULT));
        LEGAL.put(State.LISTENING, EnumSet.of(State.TRANSCRIBING, State.IDLE, State.OFFLINE, State.FAULT));
        LEGAL.put(State.TRANSCRIBING, EnumSet.of(State.THINKING, State.SPEAKING, State.IDLE, State.FAULT));
        LEGAL.put(State.THINKING, EnumSet.of(State.SPEAKING, State.IDLE, State.OFFLINE, State.FAULT));
        LEGAL.put(State.SPEAKING, EnumSet.of(State.IDLE, State.LISTENING, State.OFFLINE, State.FAULT));
        LEGAL.put(State.OFFLINE, EnumSet.of(State.IDLE, State.LISTENING, State.FAULT));
        LEGAL.put(State.FAULT, EnumSet.of(State.IDLE, State.OFFLINE, State.BOOT));
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final long bootElapsed = SystemClock.elapsedRealtime();
    private final ArrayDeque<String> trace = new ArrayDeque<>(MAX_TRACE);

    private State state = State.BOOT;
    private String detail = "initializing";
    private long stateSinceMs = bootElapsed;
    private boolean online = false;
    private int transitions = 0;
    private int events = 0;
    private int watchdogResets = 0;
    private int pollCount = 0;
    private long lastLatencyMs = -1;
    private Event lastEvent = Event.BOOT_OK;
    private Runnable recoveryTask;

    public JarvisFsm(Listener listener) {
        this.listener = listener;
        log("BOOT", "mcu-fsm/1 online");
    }

    public synchronized State state() {
        return state;
    }

    public synchronized boolean isOnline() {
        return online;
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(state, detail, SystemClock.elapsedRealtime() - stateSinceMs,
            transitions, lastEvent, online, traceText(18));
    }

    public synchronized Telemetry telemetry() {
        Runtime rt = Runtime.getRuntime();
        long heapKb = (rt.totalMemory() - rt.freeMemory()) / 1024L;
        return new Telemetry(SystemClock.elapsedRealtime() - bootElapsed, heapKb,
            transitions, events, watchdogResets, lastLatencyMs, pollCount, state, online);
    }

    /** Deterministic event dispatch. Returns false if the transition is illegal in the current state. */
    public synchronized boolean dispatch(Event ev, String info) {
        if (ev == null) return false;
        events++;
        boolean wasOnline = online;
        String note = info == null ? "" : info.trim();
        if (note.length() > 140) note = note.substring(0, 140);
        State target;
        switch (ev) {
            case BOOT_OK: target = State.IDLE; break;
            case SERVER_ONLINE:
                online = true;
                target = busy() ? state : State.IDLE;
                break;
            case SERVER_OFFLINE:
                online = false;
                target = busy() ? state : State.OFFLINE;
                break;
            case MIC_START: target = State.LISTENING; break;
            case MIC_AUDIO: target = State.TRANSCRIBING; break;
            case MIC_CANCEL: target = State.IDLE; break;
            case STT_DONE: target = State.THINKING; break;
            case STT_FAIL: target = State.FAULT; break;
            case CHAT_SEND: target = State.THINKING; break;
            case TTS_START: target = State.SPEAKING; break;
            case TTS_DONE: target = State.IDLE; break;
            case FAULT: target = State.FAULT; break;
            case WATCHDOG:
                watchdogResets++;
                target = State.FAULT;
                break;
            case RESET:
                clearRecovery();
                target = online ? State.IDLE : State.OFFLINE;
                break;
            default: target = state; break;
        }
        if (target == state) {
            boolean statusOnly = (ev == Event.SERVER_ONLINE || ev == Event.SERVER_OFFLINE);
            if (statusOnly && online == wasOnline) return true; // quiet heartbeat, no trace spam
            if (note.length() > 0) detail = note;
            log(ev.name(), note);
            emitSnapshot();
            return true;
        }
        if (target == State.FAULT || ev == Event.RESET || ev == Event.WATCHDOG || target == State.BOOT
                || LEGAL.get(state) == null || LEGAL.get(state).contains(target)) {
            apply(target, ev, note);
            return true;
        }
        log(ev.name(), "REJECTED from " + state + " -> " + target);
        return false;
    }

    /** Health-poll heartbeat: records latency and updates online/offline state without disrupting active turns. */
    public synchronized void heartbeat(boolean ok, long latencyMs, String detailText) {
        pollCount++;
        lastLatencyMs = latencyMs;
        dispatch(ok ? Event.SERVER_ONLINE : Event.SERVER_OFFLINE, detailText);
    }

    /** Check watchdog deadlines; call every second while foregrounded. */
    public synchronized void checkWatchdog() {
        long age = SystemClock.elapsedRealtime() - stateSinceMs;
        long limit = 0;
        switch (state) {
            case LISTENING: limit = 35000L; break;
            case TRANSCRIBING: limit = 90000L; break;
            case THINKING: limit = 120000L; break;
            case SPEAKING: limit = 180000L; break;
            default: break;
        }
        if (limit > 0 && age > limit) {
            dispatch(Event.WATCHDOG, "watchdog timeout in " + state + " after " + (age / 1000) + "s");
            scheduleAutoRecovery();
        }
    }

    public synchronized void reset() {
        dispatch(Event.RESET, "manual reset");
    }

    private boolean busy() {
        return state == State.LISTENING || state == State.TRANSCRIBING
            || state == State.THINKING || state == State.SPEAKING;
    }

    private void apply(State next, Event ev, String note) {
        State prev = state;
        state = next;
        stateSinceMs = SystemClock.elapsedRealtime();
        transitions++;
        lastEvent = ev;
        if (note.length() > 0) detail = note;
        log(ev.name(), prev + " -> " + next + (note.length() > 0 ? " · " + note : ""));
        if (next == State.FAULT) {
            scheduleAutoRecovery();
            final String reason = detail;
            ui.post(() -> {
                if (listener != null) listener.onFault(reason);
            });
        } else {
            clearRecovery();
        }
        emitSnapshot();
    }

    private void scheduleAutoRecovery() {
        clearRecovery();
        recoveryTask = new Runnable() {
            @Override
            public void run() {
                dispatch(Event.RESET, "auto-recovered after fault");
            }
        };
        ui.postDelayed(recoveryTask, 3000L);
    }

    private void clearRecovery() {
        if (recoveryTask != null) {
            ui.removeCallbacks(recoveryTask);
            recoveryTask = null;
        }
    }

    private void emitSnapshot() {
        final Snapshot s = snapshot();
        ui.post(() -> {
            if (listener != null) listener.onState(s);
        });
    }

    private void log(String event, String text) {
        long ms = SystemClock.elapsedRealtime() - bootElapsed;
        String line = String.format(Locale.US, "[%06.1fs] %-14s %s", ms / 1000.0, event, text);
        trace.addLast(line);
        while (trace.size() > MAX_TRACE) trace.removeFirst();
    }

    private String traceText(int tailLines) {
        List<String> all = new ArrayList<>(trace);
        int start = Math.max(0, all.size() - tailLines);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < all.size(); i++) {
            if (i > start) sb.append('\n');
            sb.append(all.get(i));
        }
        return sb.toString();
    }
}
