# JARVIS Deck — Android APK (`com.ironjarvis.deck`)

A clean-room, Gradle-free Android APK that replaces the legacy `deck.agent.app` shell
with an MCU-style event-driven native core and a cinematic Iron Man arc-reactor HUD,
plus a persistent, non-reloading WebView HUD tab. It uses a different package/signing
key, so both apps can coexist during migration.

- **Label:** JARVIS Deck
- **Package:** `com.ironjarvis.deck`
- **Version:** 3.3.0 (versionCode 11)
- **Min / target SDK:** 26 / 34
- **Size:** 111,308 bytes (108.7 KiB)
- **Dependencies:** pure Android framework Java (no AndroidX, no Gradle, no native `.so`)

## MCU core + Mark VII / Mark LV cinematic HUD (v1.1.0)

- `JarvisFsm` is the single deterministic owner of device state (`BOOT`, `IDLE`,
  `LISTENING`, `TRANSCRIBING`, `THINKING`, `SPEAKING`, `OFFLINE`, `FAULT`): legal
  transition table only, per-state watchdog timeouts with auto-recovery, bounded
  100-entry event trace, and live telemetry (`uptime`, `heap`, `transitions`, `events`,
  `watchdog_resets`, `polls`, `last_latency_ms`). Watchdog checks and pollers run only
  while foregrounded; after 60 s without interaction polling backs off automatically.
- `McuHudView` renders a hardware-layer Canvas arc reactor with concentrated two-layer
  bloom, broken crosshair, corner brackets, sparse rings, rotating tri-arc + hex lattice,
  **audio-reactive spectrum ring and waveform strip** driven by real mic level (and
  synthetic cadence while TTS speaks), degree telemetry, and battery `PWR` readout.
- **Live theming:** toggle between `MK VII` (cyan arc reactor) and `MK LV` (gold/amber)
  in System → Theme or `JarvisNative.setMcuTheme('mklv'|'mk7')`; theme persists and
  also updates the WebView HUD overlay (`data-jarvis-theme` + CSS variables).
- **Self-echo guard:** TTS is stopped before mic capture and the state trace records it.
- **Telemetry bridges:** `getMcuTelemetry()`, `resetMcu()`, `setMcuTheme(theme)`;
  deep links `mcu://state`, `mcu://diag`, `mcu://reset`, `mcu://theme`.
- Visual grammar inspired by `mahueck/J.A.R.V.I.S.-Mk.-LV-AI-Assistant` (CC BY-NC 4.0):
  no code or assets copied; all rendering is original framework Java.

## Persistent memory, Skill Forge & guardrails (v1.2.0)

Feature direction credited to Buildonaut's Brahma AI for Android demo
("An AI That Rewrites Its Code and Runs Your Phone (Free)"), re-implemented in our
own stdlib server + native APK without copying code or assets:

- **Persistent memory:** `GET/POST /api/memory`, `DELETE /api/memory?key=…`, plus
  deterministic chat commands `remember …` and `recall` (instant local replies, no
  gateway needed). APK: System → Memory or `mcu://memory`.
- **Skill Forge:** `GET/POST /api/skills`, `POST /api/skills/run`, `DELETE /api/skills?name=…`.
  Skills are reusable **prompt templates only** — no code generation, `eval`, `exec`, or
  shell execution. APK: System → Skill forge or `mcu://skills`; chat quick chip `Plan`.
- **Guardrails:** memory/skill writes reject credential-shaped values (`sk-…`, Bearer,
  JWT, `mcp_token`, private keys, API key assignments) with HTTP 400. The APK never
  reads the clipboard autonomously and never logs notification bodies or media names.
- **Bridges:** `showMemory`, `showSkillForge`, `remember`, `recall`, `forgeSkill`, `runSkill`.

## Focus / Command Dock & honest telemetry (v1.3.0)

UX and diagnostic ideas credited to the GameZ guide (`HM-dev3/GameZ`, MIT) and
Buildonaut's Brahma Evo video — clean-room, no code/assets copied:

- `DeviceReport.java`: display Hz, measured orb FPS, CPU % from `/proc/stat` deltas, RAM,
  battery %, temperature, heap, and per-feature `Guaranteed / Supported / Blocked` verdicts.
  System → Device report / Copy report, `mcu://report`, `getDeviceReport()`.
- **Focus mode** (System → Focus mode, `mcu://focus`): in-app Edge Beacon opens a compact
  Command Dock (Speak, Self-heal, Reconnect, Metrics, Exit), orb animation stops (0% GPU/CPU),
  polling backs off to 60 s, `keepScreenOn` on. Zero `SYSTEM_ALERT_WINDOW`, zero frame
  synthesis, zero game patching, zero Wireless Debugging/Shizuku, zero force-stop of other apps.
## MCU Unified v2.0.0 — V3Code · iCode · Termux

- Native System actions and `mcu://` deep links for `/api/briefing`, `/api/index?q=…`,
  `/api/cyber/scan`, `/api/stack/map`, and review-before-save `/api/draft`.
- Bridges `searchIndex`, `cyberScan`, `getStackMap`, `getBriefing`; theme toggle syncs
  with the WebView HUD via `setMcuTheme`.
- Visual/inspiration credit: `HeavenFYouMissed/V3Code` (Apache-2.0) and
  `mahueck/J.A.R.V.I.S.-Mk.-LV-AI-Assistant` (CC BY-NC 4.0) — clean-room, no code/assets copied.

- **Reviewable Evo:** `POST /api/skills/evolve` proposes a prompt-template revision
  (`review: true`) and applies only with `confirm: true`, keeping bounded revision history.
  Rejects code/shell instructions and credential-shaped values; `GET /api/policy` publishes
  the explicit safety policy (`code_execution: false`, `camera_access: false`, etc.).

## Build

```bash
cd /workspace/iron-jarvis/projects/jarvis-apk
./build.sh
```

`build.sh` runs `aapt2 compile/link`, `javac -source 8 -target 8`, `d8 --release --min-api 26`,
`zipalign`, and generates a gitignored PKCS12 keystore (`keystore/`) before `apksigner sign`
and verification. The final APK lands in `dist/JarvisDeck-1.0.0.apk` and is copied to
`/storage/emulated/0/Download/JarvisDeck-1.0.0.apk` when Downloads is writable.

## Tabs

| Tab | What it does |
| --- | --- |
| **Deck** | Native hardware-accelerated Thinking Orb, live service pills, Hex STT/TTS summary, quick actions |
| **Chat** | Native message bubbles synced with `/api/chat`, `jarvis`/`tactical` agent toggle, quick prompts |
| **Voice** | `AudioRecord` PCM16 WAV mic with adaptive voice-activity auto-stop, `/api/voice/turn`, British `Locale.UK` TTS |
| **HUD** | Persistent WebView of `http://127.0.0.1:8099/` with Thinking Orbs; lazy-created on first open, never reloads on tab switches, self-heals on render-process-gone |
| **System** | Health/self-heal reports, docs viewer, saved servers, diagnostics copy/share, web data reset |

## Design notes

- **Efficiency:** lazy WebView construction keeps cold start native-only (no WebView/Zygote
  cost until HUD is opened); 30 fps orb tick only while attached and visible; pollers stop on
  `onPause`; message and connection histories are bounded (80 bubbles / 40 events).
- **Voice:** 16 kHz PCM16 mono WAV written in-process is decoded directly by local Hex STT
  (no codec dependency). Background noise floor adapts during warmup; recording auto-stops
  ~1.35 s after speech ends (30 s hard cap). Starting a new voice turn barges in on TTS.
- **Resilience:** offline HUD page shows server URL and reason with 4 s auto-retry via
  `/api/version` and `agentdeck://` recovery buttons. Fix connection probes saved URL +
  loopback/LAN presets for a healthy `iron-jarvis` server without duplicating owners.
- **Permissions:** `RECORD_AUDIO` is requested at first mic use; `POST_NOTIFICATIONS` is
  checked before posting. Wake-audio feed remains metadata-only on the server side.

## JavaScript bridges

Registered under `DeckBridge`, `DeckNative` (legacy `deck.agent.app` compatibility) and
`JarvisNative`. Legacy surface preserved with identical signatures:
`getAppVersion()`, `getLastHealth()`, `getServerUrl()`, `getShellInfo()`, `getStatus()`,
`saveFile(String, String)`. Additional JARVIS methods include `speak`, `stopSpeaking`,
`vibrate`, `copyText`, `shareText`, `reload`, `goBack`, `openSettings`, `openTermux`,
`openUrl`, `openTab`, `setBrightness`, `keepScreenOn`, `setOrbState`, `startVoice`,
`stopVoice`, `isOnline`, `getSavedServers`, `localDiagnosticsSnapshot`, `notify`.

## Deep links

Both `agentdeck://` and `jarvis://` schemes are handled in the launcher activity and in
WebView navigation: `set-server`, `fix-connection`, `reload-hud`, `recheck-health`,
`local-diagnostics`, `local-help`, `copy-diagnostics`, `share-diagnostics`,
`selfheal-last`, `quick-actions`, `copy-start`, `open-termux`, `speak?text=…`,
`tab/deck|chat|voice|hud|system`.
