# JARVIS Deck — Android APK (`com.ironjarvis.deck`)

A clean-room, Gradle-free Android APK that replaces the legacy `deck.agent.app` shell
with a faster native command deck plus a persistent, non-reloading WebView HUD tab.
It uses a different package/signing key, so both apps can coexist during migration.

- **Label:** JARVIS Deck
- **Package:** `com.ironjarvis.deck`
- **Min / target SDK:** 26 / 34
- **Size:** ~73 KB
- **Dependencies:** pure Android framework Java (no AndroidX, no Gradle, no native `.so`)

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
| **Chat** | Native message bubbles synced with `/api/chat`, `jarvis`/`ultron` agent toggle, quick prompts |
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
