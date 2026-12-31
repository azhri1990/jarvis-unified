# Changelog

## 1.0.0 — 2026-12-30

- Installed unified Iron JARVIS stack at `/workspace/iron-jarvis`.
- Added stdlib-only `server.py` on `127.0.0.1:8099` with APK-compatible endpoints:
  `/api/health`, `/api/state`, `/api/chat`, `/api/voice/wake-watch`,
  `/api/voice/wake-watch/feed-audio`, `/api/voice/wake`, `/api/selfheal/status`,
  `/api/selfheal/last`, `/api/docs`, `/api/fs/list`, plus SPA pages.
- Added Iron Man HUD (`ui/index.html`, `ui/hud.css`, `ui/hud.js`) using the real
  `@yogesharc/thinking-orbs@0.1.2` vanilla renderer (`mountOrb`).
- Installed `@yogesharc/thinking-orbs@0.1.2` under `ui/node_modules`.
- Added JARVIS and tactical agent profile profiles in `agents/`; linked them into
  OpenCode (`/root/.config/opencode/agents/`) and larpcode
  (`/root/.larpcode/xdg/config/opencode/agents/`).
- Added `bin/iron-jarvis` CLI and `/usr/local/bin/iron-jarvis` symlink.
- Added `scripts/doctor.py`, `scripts/install.sh`, `runtime/termux/env.sh`.
- Added docs: `README.md`, `CHANGELOG.md`, `docs/REBUILD-MAP.md`,
  `docs/device-map.md`, `docs/ARCHITECTURE.md`.
- Chat routes to OmniRoute `127.0.0.1:20128`; when the gateway is unresponsive
  the server returns an explicit degraded fallback and sets orb state `waiting`.

### Post-install reconciliation (2026-12-30)

- Fixed CLI root resolution through the `/usr/local/bin/iron-jarvis` symlink and
  widened `status` health-check timeouts so a slow OmniRoute probe does not
  falsely report the HUD as unreachable.
- Reconciled `server.py` with `config/stack.json` (`orb_map` / `orb_variants`,
  normalized service states, `/api/status`, docs `architecture` mapping).
- Removed stale unused files (`ui/style.css`, old `state/runtime.json`, `__pycache__`).
- Deduplicated bridge MCP config: symlinked
  `/root/.antigem_bridge/opencode/{opencode.json,mcp_servers.json}` to the
  canonical larpcode configs (`http://127.0.0.1:33427/mcp`), retiring the dead
  `:46159` endpoint and its invalid token; originals backed up under
  `state/backups/`.
- Verified `jarvis`/`tactical` agent discovery via live `/api/agent` on both
  OpenCode `:39715` and larpcode `:33429`.

### Hex local STT integration (2026-12-30)

- Installed signed Hex `3.9.1` Linux ARM64 CLI under
  `runtime/hex/versions/3.9.1/hex` after verifying manifest size, SHA-256, and
  Ed25519 signature; wrapper `/usr/local/bin/hex` pins Hex data/config to
  `runtime/hex` to avoid larpcode XDG collisions.
- Installed and checksum-verified the default `Parakeet Unified English` model
  (`parakeet-unified-en-0.6b-Q8_0.gguf`, CPU-only inference).
- Added `stt` block to `config/stack.json` (provider `hex`, binary, support dir,
  model, language, timeout, 10 MiB audio limit, supported formats).
- Added `GET /api/stt` and `POST /api/voice/transcribe` (raw bytes or JSON
  `audio_base64`/`audio_b64`/`audio`, optional `filename`/`language`; 413/400/503/
  504/502 errors). Temp audio files in `state/tmp/` are always deleted.
- Extended `POST /api/voice/turn` to transcribe uploaded audio when no text is
  supplied, returning `transcript`, `input_source`, and STT metadata alongside
  the chat reply.
- Added HUD STT status (engine/model/version) and a local Hex file-upload panel.
- Added `iron-jarvis transcribe [--language CODE] FILE` CLI command (exit 4 on
  no speech) and Hex binary/model/endpoint checks in `iron-jarvis doctor`.
- Registered `hex mcp` as a local MCP server in the canonical shared
  larpcode/OpenCode config; prior configs backed up under
  `state/backups/hex-mcp-*`.
- Verified end-to-end: silence → `no-speech`, generated speech
  `"Hello Jarvis, status check."` → transcript `"Hello Jarvis, status check"`,
  and `hex mcp` exposes read-only meeting tools. Wake-watch feed remains
  metadata-only and never stores or transcribes audio.

### Deep audit remediation (2026-12-30)

- SPA compatibility: all 48 `.html` routes referenced by the JARVIS APK now return the
  unified HUD (200) instead of 404; legacy self-heal routes map to the self-heal view.
- Hardened `server.py`: serialized Hex transcriptions with a lock, removed an unused
  walrus variable, and closed the connection on oversized request bodies to avoid
  HTTP/1.1 keep-alive desync (413 now sends `Connection: close`).
- Hardened `iron-jarvis start`: wider health timeout, verifies the responding server is
  iron-jarvis, and replaces a stale/unresponsive PID instead of failing to bind.
- `scripts/doctor.py` now reports `Result: OK` only when there are zero warnings and
  counts warnings otherwise.
- Deduplicated docs: `docs/CHANGELOG.md` is a symlink to `../CHANGELOG.md`; rewrote
  `docs/REBUILD-MAP.md` for the symlinked OpenCode/larpcode MCP config, `hex` MCP
  server, Hex wrapper step, and secret-bearing paths. README updated for healthy
  OmniRoute and pre-provisioned Hex prerequisites.
- Added `.gitignore` excluding `state/` (token-bearing backups), `logs/`,
  `runtime/hex/`, `ui/node_modules/`, and Python caches.


### Deep unified pass (2026-12-30)

- Added live mobile deep-pass data to `docs/device-map.md`: current device state,
  phone-control policy matrix, active-notification metadata counts (no content),
  OpenCode native/WebAPK duplicate identity, Termux-side `opencode-idle` hook, full
  localhost listener scan, and canonical listener ownership.
- Wired `ARCHITECTURE` into the HUD docs panel alongside README, REBUILD-MAP,
  CHANGELOG, and DEVICE MAP.
- Extended `scripts/install.sh` to idempotently reconcile OpenCode bridge config
  symlinks to the canonical larpcode MCP configs (with backup of any regular file).
- Extended `scripts/doctor.py` with dedupe/wiring drift checks: `.gitignore` coverage,
  `docs/CHANGELOG.md` symlink, Termux env helper, and shared MCP config symlinks with
  `icode :33427/mcp` + local `hex` MCP and no retired `:46159` endpoint.
- Removed duplicate temporary audit artifacts from `/tmp`; canonical docs/configs remain
  the single owners. The duplicate Chrome OpenCode WebAPK uninstall was initiated but
  Android did not confirm it (package re-verified installed); it and the user-active
  Termux-native OpenCode CLI session sharing OmniRoute were left untouched and documented
  as manual follow-ups.

### Broad source sweep (2026-12-30)

- Surveyed local research corpus (`/storage/emulated/0/Documents/opencode-catalog`,
  1,117 catalog entries), OmniRoute v3.8.50/v3.8.51 source snapshots (including the
  redundant nested v3.8.50 copy), GitNomad JARVIS reference repos, the Download APK
  catalog (175 AgentDeck builds + `jarvis-v0.5.0-900.apk`), the canonical larpcode
  session DB, Termux config, Hex meetings, Notion/local-corpus MCP endpoints, and web
  references for OmniRoute, OpenCode PTY, Hex, Termux `RUN_COMMAND`, and Thinking Orbs.
- Recorded the inventory and canonical/reference distinctions in `docs/device-map.md`
  and the ownership table in `docs/REBUILD-MAP.md`; no new docs or runtime copies added.
- Confirmed Termux `RUN_COMMAND` remains unusable from iCode (needs `String[]` args),
  Termux private rootfs is unreadable, Hex/Notion/local-corpus sources are empty or
  unreachable, and the legacy OpenCode DB is a 4 KB placeholder while larpcode's DB is
  canonical.
- Observed OmniRoute intermittently accepting TCP while timing out on HTTP; at sweep end
  HUD health was `degraded: true` (`omniroute: unresponsive`) and chat returned the
  graceful local fallback. No PRoot-visible process exists to restart it.

### Mobile skill sweep + redesign (2026-12-30)

- Deep-scanned shared storage for `.md`/`SKILL.md`: found 5 Jarvis domain skills in
  `GitNomad/.../amanimran786-jarvis-ai/.claude/skills/`, 3 review/triage skills in
  `isair-jarvis/.claude/skills/`, and 45 OmniRoute `SKILL.md` manifests; `Operit/skills/`
  is empty. Skills remain read-only in place; enforcement mapping recorded in
  `docs/REBUILD-MAP.md`.
- Applied skill rules to runtime: `doctor` now scans stack Python/CLI for
  `shell=True`/`eval`/`exec`/unsafe load patterns, asserts `/api/fs/list` blocks path
  traversal, verifies all HUD docs buttons resolve, and checks root/voice SPA routes plus
  unknown-route 404 (packaging/security/testing/voice skills).
- Applied OmniRoute `cli-serve`/`cli-health` recovery guidance to chat's degraded reply,
  README, and architecture: host-side `omniroute restart` / `serve --daemon` then
  `omniroute health`.
- Updated architecture with the recovery ladder and redesigned rebuild map with an
  applied-skill matrix while keeping the stack stdlib-only (per `ponytail`).

### Termux / OpenCode import + Gate 1 / Gate 5 (2026-12-30)

- Imported 23 `android-control-plane` source/config/contract files, the debug APK
  (`dist/android-control-plane-debug.apk`), `GATE1_AUDIT.md`, and `gate1_and_bridge.sh`
  into `projects/android-control-plane/`, plus `runtime/termux/bashrc`; build caches and
  runtime state excluded. Registered paths in `config/stack.json` and gitignore.
- Applied Gate 1 lean audit in Termux via `/bridge/exec` with backups: 15 non-essential
  MCP servers disabled, plugins reduced from 5 to 2; `allow_fallback` and keyless combos
  preserved.
- Gate 5 bridge verified live on `:8788/bridge/health` (`status: ok`, Termux, 4 tmux
  sessions, 1 PTY); PTY WebSocket verified with isolated `jarvis_verify` session
  (`JARVIS_PTY_OK`, cleaned up); debug APK installed as `dev.icode.controlplane` v0.1.0.
  App did not stay in foreground during UI check; bridge later went unresponsive again.
- Verified OpenCode v2.7.0 and larpcode v1.1.1 installed in PRoot.

### Voice identity unification (2026-12-30)

- Set iCode Android speech language to `en-GB` (`spoken_replies: InBubble`) as the closest
  J.A.R.V.I.S. cadence; Android's TTS voice selection is user-only under
  `Settings › Accessibility › Text-to-Speech` and cannot be changed by the assistant.
- Added canonical `voice` block to `config/stack.json` and voice wording to
  `agents/jarvis.md`, README, and docs so all user-facing text/spoken replies share one
  J.A.R.V.I.S. identity.

### Skydive / Joyride (2026-12-30)

- Searched GitHub for `skydive`: found `skydive-project/skydive` (Go network analyzer)
  and the voice/screen agent family including `fundotinc/joyride` (stock Android Skydive
  foreground prototype).
- Installed local `joyride-v0.1.30.apk` and verified `inc.fun.joyride` v0.1.30 (31),
  launcher `inc.fun.joyride.MainActivity`; documented in `docs/device-map.md`.
- Confirmed from GitHub that the installed APK is byte-for-byte the official
  `fundotinc/joyride` release `v0.1.30` (`SHA-256 2659b705…db4`), cloned the MIT source
  into `projects/joyride/` (4.8 MB shallow checkout), and downloaded the release APK
  there with matching checksum. `projects/joyride/` is gitignored as an upstream checkout.
- Joyride **Start** reported “Skydive isn't available on your account” (ChatGPT Pro,
  supported regions outside EU/Switzerland/UK); account/region gate, not an install fault.
- Cloned the top open-source alternative `walidboulanouar/freefall` (MIT, 47.5k stars,
  70 MB shallow) into `projects/freefall/`; macOS 14+ / Windows+Linux preview, not Android.
  Gitignored as an upstream checkout.
- Cloned `Anil-matcha/open-skydive` (MIT, 5.1k stars, 11 MB shallow) into
  `projects/open-skydive/`; macOS voice-and-screen agent, gitignored upstream checkout.
- Reverse-engineered the shared `/v1/session` observe→plan→act protocol from
  `open-skydive` and `freefall` and implemented `scripts/skydive_android.py`
  (`iron-jarvis skydive`) — stdlib-only Android adapter over iCode MCP `:33427/mcp`
  with allowlisted phone tools, dry-run default, and J.A.R.V.I.S. voice identity.
  Verified `status`, `observe`, and `act phone_foreground` live against the device.
- Installed the Android Skydive adapter as a first-class stack component:
  `/usr/local/bin/ij-skydive` launcher (reconciled by `install.sh`), read-only
  `/api/skydive/status` and `/api/skydive/observe` HUD endpoints, and doctor checks.
- Installed `jarvis-v0.5.0-900.apk` (`deck.agent.app` v0.5.0 / 900) via Android's
  package installer, set server URL to `http://127.0.0.1:8099/`, and verified the live
  unified HUD inside the APK (`IRON JARVIS`, Hex ready, service matrix visible).

### HUD polish (2026-12-30)

- `/api/health` now publishes `voice_identity`, `skydive`, and a `recovery` hint from the
  canonical config; the VOICE/WAKE panel displays `J.A.R.V.I.S. · en-GB`,
  `iron-jarvis skydive · dry-run`, and host-side OmniRoute recovery steps.
- Versioned static asset URLs (`?v=1.0.1`) to defeat APK WebView caching; verified live
  in `deck.agent.app` after clearing its cached page data.

### iCode MCP rebind + service recovery (2026-12-30)

- iCode restarted its MCP/agentd plane, re-binding MCP from `:33427` to `:33609` and
  temporarily stopping `icode-agentd :33025`, `larpcode :33429`, and `opencode :39715`.
- Reconciled canonical bridge configs (already updated by iCode) and all active stack
  references to `:33609/mcp`; made `doctor.py` port-agnostic for loopback `/mcp` so
  future iCode rebinds do not register as config drift.
- Restarted `icode-agentd :33025`, `larpcode :33429`, `opencode :39715`, and HUD `:8099`.
  `doctor` = OK (1 warning: OmniRoute unresponsive); Skydive adapter `observe` verified
  against `:33609/mcp`.

### Full build verified (2026-12-30)

- All canonical listeners verified OPEN and healthy: HUD `:8099`, OmniRoute `:20128`,
  `icode-agentd :33025`, iCode MCP `:33609`, larpcode `:33429`, OpenCode `:39715`,
  Termux bridge `:8788` / `:8790`.
- `iron-jarvis doctor` = `Result: OK` (no warnings); `/api/chat` returned a real
  OmniRoute reply (`source: omniroute`, `OK.`); `/bridge/health` = `status: ok`.
- Pushed the canonical stack to GitHub `azhri1990/jarvis-unified` on non-destructive
  branch `iron-jarvis-unified` (`f29ae11`) using Termux's authenticated `gh`; existing
  `main` left untouched. PR: `https://github.com/azhri1990/jarvis-unified/pull/new/iron-jarvis-unified`.

### Rebuilt JARVIS Deck APK + runtime hardening (2026-12-30)

- Added `projects/jarvis-apk/` (`com.ironjarvis.deck`, "JARVIS Deck" v1.0.0, minSdk 26 /
  targetSdk 34): clean-room pure framework Java APK built without Gradle or AndroidX via
  `aapt2` + `javac` + `d8 --release` + `zipalign` + `apksigner` (`./build.sh`, ~73 KB).
  Coexists with legacy `deck.agent.app` without signature-mismatch uninstall.
- Native Deck/Chat/Voice/System tabs plus a lazily-created, non-reloading WebView HUD tab
  with Thinking Orbs, hardware-accelerated native orb, live service pills, `/api/chat`
  bubbles with `jarvis`/`tactical` toggle, PCM16 WAV mic with adaptive VAD auto-stop to Hex
  STT (`/api/voice/turn`, `/api/voice/transcribe`), `Locale.UK` TTS with barge-in,
  diagnostics/self-heal/docs dialogs, offline auto-retry HUD page, and `agentdeck://` /
  `jarvis://` deep links.
- Preserved legacy `DeckBridge` / `DeckNative` JS bridge signatures and added
  `JarvisNative`; registered the same bridge object under all three names.
- Built, signed (gitignored PKCS12 keystore), installed via `phone_package_ops`, and
  launched `com.ironjarvis.deck/.MainActivity`; verified live `/api/status` and
  `/api/health` polling from `127.0.0.1` plus `/api/chat` history sync.
- `bin/iron-jarvis` launches `server.py` in a detached session (`start_new_session=True`)
  and adopts an already-running `/api/version` server so the HUD survives shell exit
  without duplicate owners.
- `server.py` / `config/stack.json`: dynamic discovery of live `larpcode serve` and
  `opencode serve` loopback ports via `/proc` `process_match` when configured ports are
  closed; `Handler.handle_one_request` now quiet-catches speculative client resets.
- `scripts/skydive_android.py`: pre-checks `tools/list` and fails cleanly (exit 3) when
  phone-control tools are unavailable instead of emitting a traceback.
- Stopped the PRoot copy of `bridge.py` (`:8788`/`:8790`) so it cannot block Termux's
  real bridge; `doctor.py` = `OK (with 1 warning: OmniRoute unresponsive)`.

### MCU core + Mark LV cinematic HUD (v1.1.0, 2026-12-30)

- Added `JarvisFsm`: deterministic MCU-style event-driven state machine with legal
  transition table, per-state watchdog + auto-recovery, bounded 100-entry trace, and
  telemetry (`uptime`, `heap`, `transitions`, `events`, `watchdog_resets`, `polls`,
  `latency`). All pollers/watchdog stop on `onPause`; 60 s idle backoff cuts poll rate.
- Added `McuHudView`: hardware-layer Canvas arc-reactor HUD with concentrated bloom,
  broken crosshair, corner brackets, sparse rings, tri-arc + hex lattice, audio-reactive
  spectrum ring and waveform strip, `PWR` battery readout, and live `MK VII` (cyan) /
  `MK LV` (gold) theming. Visual grammar inspired by
  `mahueck/J.A.R.V.I.S.-Mk.-LV-AI-Assistant` (CC BY-NC 4.0; no code/assets copied).
- Added self-echo guard (TTS stop before mic capture), speaking-cadence orb animation,
  non-destructive `data-jarvis-theme` CSS overlay in the WebView HUD, System telemetry
  console + Theme/MCU reset actions, `mcu://` deep links, and
  `getMcuTelemetry` / `resetMcu` / `setMcuTheme` JS bridges.
- Rebuilt, signed, installed, and launched v1.1.0 (versionCode 2, ~85 KB); verified
  live `/api/status`, `/api/health`, `/api/chat` polling from the app.

### Persistent memory, Skill Forge & guardrails (v1.2.0, 2026-12-30)

- Inspired by Buildonaut's Brahma AI for Android demo
  ("An AI That Rewrites Its Code and Runs Your Phone (Free)"): re-implemented its
  strongest ideas in our own stdlib server and native APK — no code/assets copied.
- Added guarded persistent memory: `GET/POST /api/memory`, `DELETE /api/memory?key=…`,
  plus instant local `remember …` and `recall` chat commands (bounded 200 entries in
  gitignored `state/memory.json`, atomic writes).
- Added deterministic Skill Forge: `GET/POST /api/skills`, `POST /api/skills/run`,
  `DELETE /api/skills?name=…` (bounded 50 prompt templates, no code execution).
- Added `SENSITIVE_RE` guardrail rejecting token/key/credential-shaped values on all
  memory and skill writes (HTTP 400); `doctor.py` now verifies endpoints and guardrail.
- APK v1.2.0 (versionCode 3, ~93 KB): System → Memory / Skill forge dialogs, chat `Plan`
  and `Recall` chips, `mcu://memory` / `mcu://skills` deep links, and JS bridges
  `showMemory`, `showSkillForge`, `remember`, `recall`, `forgeSkill`, `runSkill`.
- Built, signed, installed, launched and verified live polling; `doctor.py` =
  `OK (with 1 warning: OmniRoute unresponsive)`.

### Focus / Command Dock, honest telemetry & reviewable Evo (v1.3.0, 2026-12-30)

- Inspired by the GameZ guide (honest compatibility verdicts, Edge Beacon, Command Dock,
  device report) and Buildonaut's Brahma Evo ("This AI Can Edit Its Own Code and Evolve"):
  re-implemented only the safe, clean-room ideas — no frame generation, no system overlay,
  no Wireless Debugging/Shizuku activation, no force-stop of other apps, no self-modifying code.
- APK v1.3.0 (versionCode 4, ~97 KB, built, `apksigner verify` clean, installed and
  launched after approval; live `/api/status` and `/api/health` polling verified):
  - `DeviceReport.java`: honest display Hz, measured orb FPS, CPU % from `/proc/stat` deltas,
    RAM, battery %, temperature, heap, and per-feature `Guaranteed/Supported/Blocked` verdicts.
  - In-app Focus mode: Edge Beacon + Command Dock (Speak, Self-heal, Reconnect, Metrics, Exit),
    0% orb animation, 60 s polling, `keepScreenOn`; zero `SYSTEM_ALERT_WINDOW`.
  - `mcu://focus`, `mcu://report`, `getDeviceReport()`, `setFocusMode()`, `isFocusMode()`.
- `server.py`: `GET /api/policy` publishes explicit safety policy; `POST /api/skills/evolve`
  proposes a reviewable prompt-template revision (`review: true`) and only applies on
  `confirm: true` with a bounded revision history; rejects code/shell instructions and
  credential-shaped values. `doctor.py` verifies the policy endpoint.

### Tiered memory, deterministic briefing & JARVIS register (2026-12-30)

- memory now supports tiers (`short`, `working`, `long`, `semantic`), pinned facts,
  inferred categories (`note`, `fact`, `preference`, `routine`, `security`) and use-count
  ranking (`POST /api/memory/use`); explicit `remember …` stores pinned long-term facts.
- `GET /api/briefing`: deterministic time/device/stack context, pinned memories, and
  honest proactive suggestions (e.g. OmniRoute recovery command) with zero LLM calls.
- Added a composed British dry-wit opening to gateway-offline replies while preserving
  exact diagnostics; `doctor.py` verifies the briefing endpoint.

### MCU Unified v2.0.0 — V3Code · iCode · Termux blend (2026-12-30)

- Clean-room, V3Code-inspired core (`mcu_core.py`, Apache-2.0 project credited as
  inspiration only, no code/assets copied): local hybrid TF-IDF + lexical + path semantic
  index over 51 canonical files (`GET /api/index`, `POST /api/index/rebuild`),
  `GET /api/context` Context Bridge, static `GET /api/cyber/scan` (28 files, 0 findings),
  review-before-save `POST /api/draft` with atomic backups, and chat `mode`
  (`chat|plan|debug|review|analyze`).
- `GET /api/stack/map`: single canonical owner map across V3Code-inspired core, iCode MCP
  `:33609`, Termux host (OmniRoute `:20128`, bridge `:8788`, recovery script), APK, Hex STT.
- MCU HUD skin (`ui/index.html`, `ui/hud.css`, `ui/hud.js?v=2.0.0`): Mark VII / Mark LV
  theme toggle synced with APK, spinning arc-reactor brand mark, reactor frame with corner
  brackets and sweeping scanlines, live `PWR / STT / GW / UP` telemetry, and tactical
  controls for Index, Context, Cyber, Stack Map, Briefing, and Draft (all escaped output).
- Termux polish: `jarvis-banner` in `runtime/termux/env.sh` and MCU header in
  `/sdcard/Download/termux-config/jarvis_recover.sh`; no secrets printed.
- APK v2.0.0 (versionCode 5, ~101 KB, built, signed, installed and launched): native
  Briefing/Index/Cyber/Stack Map/Draft actions, `mcu://` deep links, and
  `searchIndex`/`cyberScan`/`getStackMap`/`getBriefing` JS bridges.
- `doctor.py` extended with index, cyber scan, canonical owner map, and MCU HUD checks:
  `OK (with 1 warning: OmniRoute unresponsive)`.

### MCU Particle HUD rebuild + web research (v2.1.0, 2026-12-30)

- Web research across MCU JARVIS HUD lineage confirmed the reference design grammar:
  `ankitjha67/JARVIS` (particle radar core reflecting agent state, Desk weather card,
  shortcut tiles, fast-path intents, T0–T3 risk tiers), `Schnee111/shorekeeper-cascade-client`
  (3D Spectro Particle Orb), `xxjun9527/jarvis-holographic` (Iron Man AR/3D HUD),
  `opsonusdh/Termux-TUI` (Jarvis cyan/green Termux TUI), and `sam3gp8/jarvis-aio`
  (MCU-inspired goals + HUD). All clean-room, no code/assets copied.
- Rebuilt HUD (`ui/hud-particles.js`, `ui/index.html`, `ui/hud.css`, `ui/hud.js?v=2.0.0`)
  around a pure Canvas 2D 3D Fibonacci-sphere **particle constellation orb** (280 dots,
  violet rim, constellation links, orbital rings, degree dial, core flare), 3-column
  tactical rails (TABS/TIMELINE/VOICE LINE/SIGNAL SCAN | orb + weather + mode chips + matrix |
  TELEMETRY/GOALS/PROCESSING LOG), corner-bracket panels, and mobile bottom dock with
  raised glowing mic FAB.
- `server.py`: keyless cached `/api/weather` (Open-Meteo, Narsingdi District default,
  graceful offline), fast-path intents (`status`, `weather`, `time`, `brief`) with instant
  `local-fastpath` replies, and T0–T3 `risk_tiers` in `/api/policy`.
- APK v2.1.0 (versionCode 6, ~101 KB, installed & launched): `McuHudView` now renders the
  same 3D particle constellation sphere, native Desk weather card, raised central mic FAB,
  and `/api/weather` polling; verified live `/api/weather`, `/api/memory`, `/api/cyber/scan`.
- `doctor.py` adds particle HUD, weather, and fast-path checks.

### Streaming MCU v3.0.0 — maximum potential pass (2026-12-30)

- **Streaming + STOP/barge-in**: `POST /api/chat/stream` (SSE `meta/delta/done/stopped`,
  OmniRoute `stream: true` with sentence-chunk offline fallback), `POST /api/stop` cancel
  registry; HUD token-diff reader with `speechSynthesis` sentence TTS and ■ STOP; APK
  `HttpApi.streamPost`, ChatPanel ■ STOP + mode chip (chat/plan/debug/review/analyze),
  `JarvisNative.stopStream()`.
- **Governance**: `/api/audit` (500-line append-only JSONL), `/api/undo` (last 50 reversible
  file/memory/skill restores), `/api/approvals` + `/api/approvals/respond` (T2/T3
  ALLOW/DENY cards), HUD floating approval card, APK Tasks / Approvals / Undo / Audit dialogs.
- **Live Desk**: `/api/events` SSE event bus, `/api/desk` tasks & notes CRUD, HUD TIMELINE
  live task add/toggle, APK Desk dialog.
- APK v3.0.0 (versionCode 7, ~105 KB, built, signed, installed, launched); bridges
  `stopStream`, `undoLast`, `getAudit`, `getApprovals`, `getDesk`, `addDeskTask`;
  `mcu://stop|undo|audit|approvals|tasks` deep links.
- `doctor.py` adds streaming + governance checks; `docs/GAP-ANALYSIS.md` updated with
  closed gaps. `OK (with 1 warning: OmniRoute unresponsive)`.

### Tactical research + defect rectification (v3.0.1, 2026-12-30)

- Researched the defensive-AI ecosystem (collective Memory/Skill/Harness Hubs,
  3-tier approvals + emergency STOP + guarded nightly self-review, multi-model
  super-agent desktop, sovereign local workbench, agent HUD, and MCU canon).
  Findings in `docs/TACTICAL-RESEARCH.md` (served at `/api/docs?name=tactical-research`).
- Rewrote `agents/tactical.md` as a tactical, terse, evidence-first defensive security and
  authorized-repair subagent with collective memory/skill distillation, T0–T3 consent,
  STOP compliance, and strict secret/consent red lines.
- **Rectified defects:**
  - APK `startPolling()` had 3 duplicate weather schedulers (caused burst `/api/weather`
    requests); now exactly one 600 s poller.
  - `Prefs.normalizeUrl()` rejected invalid schemes (`javascript:`, `file:`) and empty hosts.
  - `ui/hud.js` double-escaped plain-text strings passed to `textContent` (`setBlock` /
    `mcuDrawer`); introduced `plain()` for raw text, kept `esc()` for `innerHTML`.
  - `server.py` `call_gateway_stream()` mishandled non-SSE JSON gateway replies; now parses
    `choices[0].message.content` as a single delta.
  - `memory_add()` rejected non-ASCII keys (e.g. Bengali); now allows printable Unicode
    keys while still blocking control chars, `..`, and leading `/`.
  - Stale port facts in `README.md`, `docs/device-map.md`, `docs/REBUILD-MAP.md`,
    `docs/ARCHITECTURE.md` corrected: agentd uses `--port 0` (ephemeral), larpcode/OpenCode
    live ports are discovered dynamically via `/proc` (`40089` / `42289`), configured
    `:33429`/`:39715` are fallbacks only.
- APK v3.0.1 (versionCode 8), docs viewer includes `gap-analysis` + `tactical-research`.

### J.A.R.V.I.S. UNIFIED CORE (v3.1.0, 2026-12-30)

- Merged JARVIS and TACTICAL CORE into one canonical identity: `agents/jarvis.md` now defines
  both registers (composed British JARVIS · cold evidence-first TACTICAL CORE);
  `agents/tactical.md` is a symlink alias, and `config/stack.json` marks `alias_of: jarvis`.
- `server.py`: `load_agent_text()` resolves aliases, `register_hint()` + `mode: tactical`
  activate the tactical register in `/api/chat`, `/api/chat/stream`, and `/api/skills/run`;
  `offline_reply()` and `/api/policy` / `/api/stack/map` report the unified core.
- HUD and APK now show one unified core with a `TACTICAL` mode chip / cycle instead of
  two separate agent buttons; existing `agent: tactical` calls remain compatible.
- APK v3.1.0 (versionCode 9) built & signed; `docs/TACTICAL-RESEARCH.md` records the merge.

### Research cycle: RRF-5 retrieval, Context Bridge, 6-theme HUD (v3.2.0, 2026-12-30)

- Researched `openclaw-jarvis-ui` (6 HSL themes, power-save 60→15 fps, SSE monitor),
  `jarvis_ai` (cinematic boot, STOP, approval cards), `V3Code` Beast/Context Bridge,
  and OmniRoute diagnostics (`cheaper-inference/OmniRoute`; host-side `:20128` remains
  Termux-owned and unresponsive from PRoot).
- `mcu_core.py`: upgraded `/api/index` to **5-signal Reciprocal Rank Fusion** (TF-IDF,
  exact phrase, identifier/symbol, path, recency) with structure-aware chunk counts;
  added `context_symbols()` Context Bridge returning real function/class signatures,
  surfaced in `/api/context`.
- HUD: 6 MCU palettes (`mk7`, `mklv`, `crimson`, `emerald`, `arctic`, `violet`),
  persisted power-save mode (throttles particle canvas ~11 fps, disables scanlines),
  and cinematic boot (`B` key / BOOT button). Fixed missing explicit `mk7` CSS selector.
- Termux: added `jarvis-boot` in `runtime/termux/env.sh` (HUD/OmniRoute/bridge check, no secrets).
- APK v3.2.0 (versionCode 10, 111,308 bytes / 108.7 KiB): 6 palette parity with HUD, installed & launched;
  verified single weather poll cadence and live `/api/health`, `/api/weather` requests.

### MCU animation & reference-parity pass (v3.3.0, 2026-12-30)

- Rebuilt particle orb (`ui/hud-particles.js`): **900-point** dense plasma sphere,
  animated jittered energy filaments, 2 glowing orbital rings with orbiting light beads,
  12 floating polygon shards, expanding state-change ripples, rotating degree dial,
  pulsing core flare + concentric rings. Power-save throttles ~11 fps and strips filaments.
- HUD CSS/JS animations: pulsing `● THINKING…` state pill (`Processing request…`),
  shimmering colored metric bars (services/uptime/STT/battery), glowing priority badges
  (`completed`/`high`/`medium`/`low`), cinematic boot flicker, greeting by user name
  (`Sajat Hossain`), language tile (English UK ↔ Bengali), big numeric hero metric.
- Native `McuHudView`: 560 dense particles, plasma filaments, orbital beads, floating
  shards, state ripples, core pulse rings, faster active spin; APK Deck greeting by name,
  two-line state pill, Screen Sharing / Memories / Language tiles, `en-GB` ↔ `bn-IN`
  TTS language via `Prefs` / `TtsEngine` / `JarvisNative.setTtsLanguage` / `mcu://language`.
- `config/stack.json` voice adds `user_name` + `languages`; `/api/policy` exposes both.
- APK v3.3.0 (versionCode 11, 111,308 bytes / 108.7 KiB) built, `apksigner verify` clean,
  installed & launched after approval; doctor adds reference HUD + plasma animation check.
- Verified OmniRoute `:20128` accepts TCP but times out on `/`, `/health`, `/api/health`,
  `/v1/health`, `/dashboard` — host-side stuck process, not a health-path mismatch.
- Voice turn graceful `no_speech` verified with local synthetic WAV (`audio_retained: false`).
- Added HUD animated link-state dot + degraded-service recovery banner (`FIX CONNECTION`
  re-runs `/api/selfheal/run` and shows the Termux recovery command); extended
  `/sdcard/Download/termux-config/jarvis_recover.sh` with a final 3-endpoint boot check.
- `doctor.py` adds RRF-5, unified core, Context Bridge, and 6-theme checks: `OK (1 warning)`.

### Fused Deck/HUD, homescreen fit, AQI & music handoff, unnamed tactical core (v3.6.0, 2026-12-30)

- Fused the Deck and HUD tabs into one persistent, non-reloading WebView surface; removed
  `DeckPanel.java` (single owner: `HudWebView`). Native chrome hides on Deck for a full
  homescreen fit and toggles via the right-edge `‹` handle (`JarvisBridge.toggleChrome`);
  HUD dock links route to native tabs (`HudWebView.onTabRequest`).
- Mobile homescreen CSS: single-column MCU layout, 900-particle plasma orb sized
  `min(40vh, 280px)`, hidden desktop rails behind `TACTICAL RAILS`, power-save/focus sync.
- Added keyless Open-Meteo Air Quality to `/api/weather` (`us_aqi`, `aqi_label`, `pm2_5`,
  `pm10`, 10-min cache), AQI + fast-path intents (`aqi`, `air quality`, `haze`, `pm2.5`),
  `#wx-aqi` HUD readout, and Spotify deep-link music handoff (`MUSIC` tile + `play music`).
- Removed the former named tactical persona from all visible surfaces, profiles, docs, and
  APK strings while keeping the defensive-security subsystem fully functional as the
  unnamed **Tactical Register**: `agents/tactical.md -> jarvis.md`, `config/stack.json`
  `alias_of: jarvis`, `mode: tactical` / `agent: tactical`, `register_hint()`, T0–T3
  approvals, `/api/stop`, `/api/policy`, `docs/TACTICAL-RESEARCH.md`.
- APK v3.6.0 (versionCode 14, 107,212 bytes / 104.7 KiB) built, `apksigner verify` clean;
  `doctor.py` exact-size check and README updated to v3.6.0.

### Home-tab device telemetry, OmniRoute CLI install, Harness² merge (v3.7.0, 2026-12-30)

- Added one canonical home-tab `DEVICE TELEMETRY` strip (CALL, MESSAGES, NOTIFICATIONS,
  BATTERY, RAM, CPU, GPU, MEMORY) consumed by a single `refreshDeviceTelemetry()` in
  `ui/hud.js`: native APK `DeviceReport.telemetryJson()` on device, stdlib
  `/api/device/telemetry` on host browser. Counts/levels only — no call numbers or
  notification/message bodies. `JarvisNotificationCounter` is an opt-in
  `NotificationListenerService` that counts active messaging notifications only.
- Installed canonical OmniRoute CLI `3.8.56` into the shared global Node modules
  (`/usr/local/bin/omniroute`), with one XDG config/data dir
  (`/root/.larpcode/xdg/config/omniroute`); removed duplicate package `.env` template.
- Installed `google-research/harness2` (Apache-2.0) under `projects/harness2` with its own
  Python 3.12 venv and `/usr/local/bin/harness2`, `harness2-demo`; verified credential-free
  demo (`2 tasks completed, 0 failed`). Uses the canonical OpenCode executor; no second
  agent runtime or duplicate config.
- APK v3.7.0 (versionCode 15, 107,212 bytes / 104.7 KiB) built and signature-verified.
- Fixed HUD `hud.js` module abort (`stopBtnHandlerAttached` undeclared) so the WebView HUD
  now actually runs its weather/AQI/telemetry/service-matrix renderers; added opt-in tap
  actions on CALL (dialer handoff; no `READ_PHONE_STATE` permission) and
  MESSAGES/NOTIFICATIONS (opt-in notification listener settings), plus `/proc/loadavg`
  and reflective `Os.getloadavg()` CPU fallbacks.
- APK v3.8.0 (versionCode 16, 111,308 bytes / 108.7 KiB) built and signature-verified.
- APK v3.8.1 (versionCode 17, 111,308 bytes / 108.7 KiB): hardened `DeviceReport.sampleCpu()`
  so `/proc/loadavg` fallback always runs and feeds the home CPU tile.
- APK v3.8.2 (versionCode 18, 111,308 bytes / 108.7 KiB): NaN-safe CPU sampling fallback.
- APK v3.8.3–v3.8.6 (versionCode 19–22, 111,308 bytes / 108.7 KiB): on-demand CPU sampling,
  no `READ_PHONE_STATE` permission (CALL tile hands off to dialer; no call numbers or
  notification bodies read), reflective `Os.getloadavg()`, sysfs clock, and honest CPU
  architecture/core fallback (`ARM64·8c`) when the device blocks `/proc` load/clock reads.
- Deduplication pass: one canonical APK (`JarvisDeck-3.8.2.apk`) and one HEAD bundle in
  `Download/`; removed stale APK/bundle copies, OmniRoute install staging dirs and duplicate
  `.env` template; `/api/stack/map` now lists `Harness2` and `OmniRoute CLI` as canonical
  owners with no second agent runtime or model gateway.
- APK v3.8.6 (versionCode 22, 111,308 bytes / 108.7 KiB): CALL hands off to dialer without
  `READ_PHONE_STATE`; CPU tile falls back to honest `ARCH·cores` when `/proc` load/clock
  reads are blocked by device policy.
- Full fault resolution: with explicit user consent, cleared the wedged host-side Termux
  listener on `:20128` via Shizuku, started canonical OmniRoute `3.8.56` bound to
  `127.0.0.1` with one data dir (`/root/.omniroute`), and configured credential-free
  noauth providers (`aihorde`, `cloudflare-playground`, `duckduckgo-web`) — live chat
  verified through `/v1/chat/completions`. Extracted `fast_path_reply()` + `MODE_HINTS` as
  single owners shared by `/api/chat` and `/api/chat/stream`, so local intents are instant
  on both endpoints. `doctor.py`: `Result: OK` (zero warnings).

### Release check, notification-access affordance, distill review UI (2026-12-31)

- One-command release verification (#8): new `scripts/release-check.sh` and CLI passthrough
  `iron-jarvis release-check [--build-apk|--no-bundle]`. Runs in-memory Python `compile()`
  (scoped via `mcu_core._allowed_rel`, no `.pyc` writes), `node --input-type=module --check`
  on `ui/hud.js` and `ui/hud-particles.js`, `bash -n`, legacy-name scan, offline unit suites
  (`test_skills_ppc.py`, `test_gateway.py`), `build-manifest.json` ↔ `stack.json` freshness
  check with automatic `./build.sh` when stale, exact APK byte/sha256 verification, live
  `doctor.py`, and dirty-tree reporting. Never auto-commits, auto-pushes, or restarts the
  server. Builds bundles atomically (`mktemp` → `git bundle create` → `git bundle verify` →
  `mv`) to `/storage/emulated/0/Download/iron-jarvis-unified-HEAD.bundle` (fallback `state/`),
  prints exact bytes / KiB / sha256 and the manual host-Termux push command. `doctor.py`
  now verifies `release-check.sh` exists and is executable and checks the new HUD hooks.
- Notification-access telemetry + deep link (#9, APK v3.8.9 versionCode 25, 111,308 bytes /
  108.7 KiB, sha256 `31868a55479438877d901151b936d34b604361866880c67e4435be2cd3183641`):
  `JarvisNotificationCounter.isAccessGranted(ctx)` reads `Settings.Secure`
  `enabled_notification_listeners` and matches exact `ComponentName` package/class, so
  `DeviceReport.notification_access` now means permission granted while the new
  `notification_listener_bound` field reports transient service binding (host telemetry
  also includes `notification_listener_bound: false`). `bridgeOpenNotificationSettings()`
  uses `ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS` with
  `EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME` on API 27+, falling back to
  `ACTION_NOTIFICATION_LISTENER_SETTINGS` then `"android.settings.NOTIFICATION_SETTINGS"`.
  HUD MESSAGES / NOTIFICATIONS tiles are whole-tile buttons (click + Enter/Space, ARIA
  labels) with a `!` flag and visible `#dev-notif-note` when access is off on `NATIVE`,
  `n/a` + info note on host, and an informational binding note when granted but unbound.
  Verified live on device: installed `3.8.9` (`version_code` 25) via PackageInstaller.
- Review UI for distillation drafts (#10): native Skill Forge dialog gains "Distill from
  memory (review only)" (`showDistillReviewDialog` → `showDistillDraftReview` →
  `confirmDistillSave`) with editable name/prompt, evidence key/use counts, validation that
  keeps the review dialog open on invalid input, and a second explicit confirm before
  `POST /api/skills` (Discard writes nothing). HUD drawer bar gains `SKILLS` (`data-mcu="skills"`)
  and a sibling `#mcu-drawer-custom` container alongside `<pre id="mcu-output">` (reset and
  hidden by `mcuDrawer` for all non-skills actions). `openSkillsDrawer()` lists saved skills,
  offers `min_uses` (1–20) and optional draft name inputs, renders draft cards supporting both
  `{drafts: [...]}` and single-draft `{suggested_name, prompt, evidence, composed_score}`
  responses, and uses DOM `createElement`/`textContent`/`.value` only (zero `innerHTML`).
  Saving requires `window.confirm` (explicitly warns when overwriting an existing
  case-insensitive skill name after re-fetching `/api/skills`); drafts are never auto-saved.
  `SAFETY_POLICY` documents distillation as review-only T2 with explicit save.
- `mcu_core.cyber_scan()` now calls `build_index(root, force=True)` so security scans never
  report findings from a stale 300-second cached index after files change; `doctor.py` now
  prints the real finding count and first offending location on failure instead of a
  hardcoded `0 findings`. All checks pass (`doctor.py Result: OK`, `cyber protection scan`
  clean at 33 files / 0 findings, both offline unit suites PASS).

### Quota visibility, HN concurrency, single-source APK version (2026-12-31)

- Kilo free-tier quota meter (#5): rolling 1-hour in-memory counters (`_GW_CALLS`,
  `_GW_FALLBACKS`, lock-guarded) record every `kg/*` gateway attempt and every fallback
  attempt in both `call_gateway` and `call_gateway_stream`. Exposed as `gateway_quota`
  (`used_last_hour`, `hourly_limit: 200`, `remaining_estimate`, `fallback_attempts_last_hour`)
  in `/api/health` and rendered on the HUD's OmniRoute service row. Verified live: one real
  Kilo call incremented `used_last_hour` to `1` / `remaining_estimate` `199`.
- `hn_brief()` (#6): fetches the top 3 HN items concurrently via `ThreadPoolExecutor`
  (2.5 s topstories / 2.0 s item timeouts, per-item failure isolation) instead of 4 sequential
  3 s fetches. Serves `"Top Hacker News (cached): ..."` when stale cache exists on upstream
  failure, honest unavailable line only with empty cache. Live `tech news` fast-path: 1.36 s.
- Single-source APK version (#7): `config/stack.json` now carries `version_code` alongside
  `version`. `projects/jarvis-apk/build.sh` reads both from `stack.json`, generates
  `src/com/ironjarvis/deck/VersionInfo.java`, syncs `AndroidManifest.xml` version attributes,
  removes stale `JarvisDeck-*.apk` (+ `.idsig`) from `dist/`, and writes
  `dist/build-manifest.json` (`version`, `version_code`, `apk`, `bytes`, `sha256`).
  `MainActivity.java` and `SystemPanel.java` reference `VersionInfo.VERSION_NAME` instead of
  hardcoded `3.8.8` (compile-time inlined, keeping exact APK size at 111,308 bytes / 108.7 KiB).
- `scripts/doctor.py` now enforces `gateway_quota` presence in `/api/health`, APK build
  manifest ↔ `stack.json` agreement, single canonical APK in `dist/`, exact byte count and
  sha256 from `dist/build-manifest.json` (replacing hardcoded filename/size), and `aapt2 dump
  badging` `versionCode`/`versionName` agreement. Result: OK, no warnings/failures.
- `scripts/test_gateway.py` extended with `test_quota_and_hn` (hour-window pruning, fallback
  counting, end-to-end `call_gateway` quota recording, HN fresh cache zero-network, concurrent
  fetch wall-time bound <0.65 s vs 0.75 s sequential, stale-cache fallback, empty-cache failure),
  with full save/restore of in-memory state.

### Gateway resilience & guarded restart (2026-12-31)

- Fixed shared failure domain: `fallback_model` changed from `auto/best-coding` (which resolved
  live back to `kilo-auto/free`, the same provider as primary) to independent
  `aihorde/koboldcpp/Llama-3.2-3B-Instruct`. Verified live: forced primary failure fell back to
  `koboldcpp/Llama-3.2-3B-Instruct` with a valid reply.
- Bounded chat outage latency: per-attempt `timeout_seconds` reduced 30 → 12 s and total
  primary+fallback budget capped via `total_timeout_seconds: 26` (was up to 60 s). Empty or
  `None` completions (e.g. reasoning-only output) now trigger fallback instead of returning
  an empty reply.
- Streaming safety: `call_gateway_stream()` only retries on fallback when no partial tokens
  have been sent to the client yet, preventing duplicated text on mid-stream drops.
- `bin/iron-jarvis`: added preflight (`py_compile` on `server.py`/`mcu_core.py`, `stack.json`
  gateway validation, `fallback_model != default_model` assertion) before stopping a running
  server on `restart` or spawning on `start`; `wait_health` now requires HTTP 2xx and
  `"ok": true` rather than any curl exit 0.
- Added offline `scripts/test_gateway.py` (fallback independence, deadline budgets, empty
  completion, mid-stream partial no-retry, STOP cancellation, live in-process HTTP
  `/api/chat` + `/api/chat/stream` `MODE_HINTS` regression checks). Wired both unit test
  scripts into `scripts/doctor.py`.

### Keyless free LLM + public API merge (v3.8.8, 2026-12-31)

- Researched `mnfst/awesome-free-llm-apis` and `TonnyL/Awesome_APIs` (clean-room READMEs;
  findings in `docs/API-RESEARCH.md`, served at `/api/docs?name=api-research`).
- Added `kilo-gateway` (`kg/kilo-auto/free`, no key, 200 req/hr/IP) inside the single
  OmniRoute gateway; `config/stack.json` sets `default_model = kg/kilo-auto/free` and
  `fallback_model = auto/best-coding`. Both `call_gateway()` and `call_gateway_stream()`
  retry once with the fallback before an honest offline reply. Measured `/api/chat`
  latency dropped from ~12–17 s to **0.9–2.4 s**; streaming verified.
- Added keyless Hacker News headlines via `hn_brief()` + fast-path intents
  (`tech news`, `hacker news`, `hn`, `news briefing`), 10-min cache, 3 s timeout.
- Fixed `MODE_HINTS` scoping bug in `/api/chat/stream` by removing the duplicate local
  definition (single global owner).
- APK v3.8.8 (versionCode 24, 111,308 bytes / 108.7 KiB) adds `api-research` to docs viewer.

### Guarded Harness² Propose–Probe–Compose skill evolution (v3.8.7, 2026-12-30)

- Wired `google-research/harness2`'s Propose–Probe–Compose recursion into
  `/api/skills/evolve` (`skills_evolve`, `_ppc_probe`) as a clean-room, stdlib-only engine:
  `k` general + `k` domain-specific prompt-template candidates, deterministic guardrail /
  retention / relevance / conciseness / dedup probes, and one composed revision from the
  strongest surviving candidates. T2 `confirm=true` required before any write; full
  before/after rollback, adopted IDs and scores stored in `skills.json` `revisions` and
  `/api/audit`. `PPC_UNSAFE_RE` refuses code/shell instructions and any attempt to weaken
  approvals, consent, privacy, secrets, or guardrails. No second agent runtime, no code
  generation or execution.
- Added `docs/HARNESS2-INTEGRATION.md` (served at `/api/docs?name=harness2`, HUD + APK
  docs viewers), `scripts/test_skills_ppc.py` (offline unit checks), and a doctor check.
- APK v3.8.7 (versionCode 23, 111,308 bytes / 108.7 KiB) exposes the new doc in its viewer.
- Added guarded collective distillation (`POST /api/skills/distill`): recurring safe
  memories (`uses >= 2`) compose a review-only prompt-template skill draft citing keys and
  use counts; memories touching approvals, privacy, secrets, money, or security are excluded,
  and nothing is created or applied without explicit T2 confirmation. Unit-tested in
  `scripts/test_skills_ppc.py`.
- Latency pass: removed browser-dependent noauth providers (`duckduckgo-web`,
  `cloudflare-playground`) that required unavailable Playwright Chromium, leaving one active
  credential-free `aihorde` connection inside the single OmniRoute gateway; live chat
  latency dropped from ~16.8 s to ~12.2 s with deterministic routing.
