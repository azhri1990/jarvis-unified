# Iron JARVIS — Unified Stack

One deduplicated, self-contained stack that merges **JARVIS + TACTICAL CORE + Iron Man HUD +
Thinking Orbs + Termux + OpenCode/larpcode + iCode MCP + OmniRoute** into a single runnable
project installed in iCode.

- **Location:** `/workspace/iron-jarvis`
- **HUD / API server:** `http://127.0.0.1:8099` (matches the JARVIS Android APK's default)
- **Launcher:** `iron-jarvis` → `/usr/local/bin/iron-jarvis`
- **Model gateway:** OmniRoute `http://127.0.0.1:20128` (single canonical provider)
- **Unified identity:** `J.A.R.V.I.S. UNIFIED CORE` — one canonical core (`agents/jarvis.md`;
  `agents/tactical.md` is a symlink alias) with composed JARVIS and cold tactical registers,
  selected via `mode: tactical` or `agent: tactical` (research: `docs/TACTICAL-RESEARCH.md`).
- **Agent runtime:** larpcode `serve` (canonical; live port discovered via `/proc`, configured fallback `:33429`) + OpenCode CLI/server (`serve`, discovered dynamically, fallback `:39715`)
- **Phone / MCP plane:** iCode agentd (`--port 0`, ephemeral), iCode MCP `:33609`
- **Local STT:** Hex `3.9.1` (signed Linux ARM64 CLI) with `Parakeet Unified English`
- **Voice identity:** J.A.R.V.I.S. (`en-GB`, calm British male cadence); iCode Android
  speech set to `en-GB` with `spoken_replies: InBubble`. Android's specific TTS voice
  pack is user-only under `Settings › Accessibility › Text-to-Speech`.

## Quick start

```bash
iron-jarvis start       # start HUD + API on 127.0.0.1:8099
iron-jarvis status      # process + /api/health JSON
iron-jarvis doctor      # install and service diagnostics
iron-jarvis release-check # syntax, tests, APK check, live doctor, verified git bundle
iron-jarvis chat "status report"
iron-jarvis chat --agent tactical "audit exposed ports"
iron-jarvis transcribe /path/to/audio.wav
iron-jarvis stop
```

### Android APK — JARVIS Deck

`projects/jarvis-apk/` builds `com.ironjarvis.deck` (JARVIS Deck v3.8.9, 111,308 bytes / 108.7 KiB, pure
framework Java, no Gradle/AndroidX). It coexists with the legacy `deck.agent.app` and
provides an MCU-style deterministic FSM core (`JarvisFsm`) with watchdog + telemetry, a
cinematic Mark VII / Mark LV arc-reactor HUD (`McuHudView`) with audio-reactive spectrum
and live theming, honest device telemetry (`DeviceReport`) and an in-app Focus / Edge Beacon
Command Dock, persistent memory (`remember`/`recall`, `/api/memory`), a deterministic
prompt-template Skill Forge with reviewable evolution (`/api/skills`, `/api/skills/evolve`),
review-only collective distillation (`/api/skills/distill`) with native and HUD draft-review
cards (nothing saves without an explicit `POST /api/skills` confirmation, warning before
case-insensitive name overwrites) and an explicit safety policy (`/api/policy`), native
Deck/Chat/Voice/System tabs, a persistent non-reloading WebView HUD tab with Thinking Orbs,
local Hex WAV voice turns, `Locale.UK` TTS with self-echo guard, `agentdeck://` / `jarvis://` /
`mcu://` deep links, and legacy-compatible `DeckBridge` / `DeckNative` JS interfaces. Deck and
HUD are fused into one persistent WebView surface; the native app bar hides on the Deck tab
and returns via the right-edge `‹` handle.

MESSAGES / NOTIFICATIONS telemetry tiles distinguish listener permission grant
(`notification_access` from `Settings.Secure` `enabled_notification_listeners`) from
transient service binding (`notification_listener_bound`). When access is off in the APK,
both tiles show `!` and open the detail notification-listener settings page directly
(`ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS` on API 27+, falling back to the listener
list); in a host browser they show `n/a` with an explanatory note instead of an alarm flag.
Counts are category-only — notification text, titles, and senders are never read.

```bash
cd projects/jarvis-apk && ./build.sh
# signed APK: dist/JarvisDeck-3.8.9.apk + dist/build-manifest.json (also copied to shared Download/)

# One-command release verification (never commits, never pushes, never restarts the server):
iron-jarvis release-check                 # or ./scripts/release-check.sh
iron-jarvis release-check --build-apk     # force APK rebuild
iron-jarvis release-check --no-bundle     # checks only
```

`release-check` runs in-memory Python `compile()` syntax checks (scoped via
`mcu_core._allowed_rel`), HUD ES-module `node --check`, `bash -n`, forbidden legacy-name
scan, `test_skills_ppc.py` + `test_gateway.py`, APK manifest freshness (auto-builds via
`build.sh` when stale) + byte/sha256 verification, live `doctor.py`, dirty-tree warning, and
an atomic `mktemp` → `git bundle create` → `git bundle verify` publish to
`/storage/emulated/0/Download/iron-jarvis-unified-HEAD.bundle` (with exact bytes / KiB /
sha256 and the manual host-Termux fetch/push command). GitHub push always remains a manual
step run by the user in host Termux.

Version is single-sourced from `config/stack.json` (`version` + `version_code`): `build.sh`
generates `src/com/ironjarvis/deck/VersionInfo.java`, syncs `AndroidManifest.xml`, removes
stale `JarvisDeck-*.apk` files from `dist/`, and writes `dist/build-manifest.json`
(exact `bytes` and `sha256`). `scripts/doctor.py` enforces manifest↔`stack.json` agreement,
single-APK presence, exact byte size, sha256, and `aapt2` badging.

Streaming SSE chat + STOP/barge-in (`/api/chat/stream`, `/api/stop`), interactive T2/T3
approval cards (`/api/approvals`), 50-step undo (`/api/undo`), action audit (`/api/audit`),
live event bus (`/api/events`), and Desk tasks/notes (`/api/desk`) are all included.

## MCU Unified — V3Code · iCode · Termux

One canonical owner per function, no duplicate servers or agents:

- **V3Code-inspired (`mcu_core.py`):** tiered persistent memory, local hybrid TF-IDF +
  lexical + path semantic index (`/api/index`, `/api/context`), static Cyber Protection
  scan (`/api/cyber/scan`), review-before-save Drafts (`/api/draft`), chat modes
  (`chat|plan|debug|review|analyze`). Inspired by `HeavenFYouMissed/V3Code` (Apache-2.0);
  no code or assets copied, no telemetry, no code execution.
- **iCode:** MCP tool plane `:33609/mcp`, phone control, canonical agent runtime.
- **Termux:** host OmniRoute `:20128`, bridge `:8788`, `jarvis_recover.sh`, MCU boot banner.
- **HUD:** Mark VII / Mark LV MCU particle-constellation skin (`ui/hud-particles.js`,
  `ui/hud.css?v=2.0.0`) — 3D dot sphere with violet rim, orbital rings, degree dial,
  corner-bracket rails (TABS/TIMELINE/TELEMETRY/GOALS/PROCESSING LOG), Desk weather
  (`/api/weather`, keyless Open-Meteo), mode chips, mobile mic dock, and tactical
  Index / Context / Cyber / Map / Briefing / Draft controls.
- **Fast-path & safety:** instant local intents (`status`, `weather`, `time`, `brief`)
  plus T0–T3 `risk_tiers` in `/api/policy`.

Open the HUD at `http://127.0.0.1:8099/` (or install the JARVIS APK and point it at the
local default; it expects this exact port and API). All 48 `.html` routes referenced by
the APK (e.g. `agents.html`, `audit.html`, `models.html`, `usage.html`, `mobilebar.html`)
return the unified SPA; primary views live at `/`, `/chat.html`, `/voice.html`,
`/selfhealstatus.html`, `/docs.html`, and `/fs.html`, and other legacy names render the HUD.

## Layout

```
/workspace/iron-jarvis/
├── server.py                  # stdlib HTTP server + API (no third-party deps)
├── bin/iron-jarvis            # CLI: start/stop/restart/status/doctor/release-check/chat/transcribe/logs
├── config/stack.json          # canonical ports, service URLs, STT, orb mapping, roots
├── agents/jarvis.md           # JARVIS primary agent profile
├── agents/tactical.md           # TACTICAL CORE security/autonomy subagent profile
├── ui/index.html              # Iron Man HUD (SPA for all APK pages)
├── ui/hud.css, ui/hud.js      # HUD styling + Thinking Orbs state rendering
├── ui/node_modules/@yogesharc/thinking-orbs  # official package v0.1.2
├── runtime/hex/               # Hex 3.9.1 CLI (current -> versions/3.9.1) + model
├── runtime/termux/env.sh      # Termux environment snippet (no secrets)
├── scripts/install.sh         # idempotent reinstall/wiring script
├── scripts/doctor.py          # diagnostics
├── scripts/release-check.sh   # one-command release verification + verified git bundle
├── docs/                      # architecture, device map, rebuild map, changelog
├── state/                     # orb-state.json, selfheal.json, server.pid
└── logs/server.log            # server log
```

## API surface (APK-compatible + stack extensions)

| Method | Path | Purpose |
|---|---|---|
| GET | `/` `/chat.html` `/voice.html` `/voiceturn.html` `/wake-watch.html` `/wakewatch.html` `/docs.html` `/fs.html` `/selfhealstatus.html` | Iron Man HUD SPA views |
| GET | `/api/health` | Server info, orb state, voice state, service probes |
| GET | `/api/status` | Compact orb + voice state |
| GET/POST | `/api/state` | Read or set Thinking Orbs state (`idle`, `working`, `reasoning`, `searching`, `compacting`, `webfetch`, `using`, `retrying`, `waiting`, `background`) |
| GET | `/api/orbs` | State → orb mapping |
| POST | `/api/chat` | Chat proxy to OmniRoute (`{message, agent}`) |
| GET | `/api/chat` | Recent chat history (in memory) |
| POST | `/api/voice/wake-watch/feed-audio` | Mic-feed sink for the APK (counts bytes/chunks, never stores audio) |
| GET/POST | `/api/voice/wake-watch` | Wake-watch status / enable / wake word |
| POST | `/api/voice/wake` | Record a wake event |
| POST | `/api/voice/turn` | Text turn, or audio turn via `audio_base64`/`audio_b64`/`audio` (or raw audio) when no text is given |
| GET | `/api/stt` | Local STT engine status (provider, binary, model, readiness) |
| POST | `/api/voice/transcribe` | Transcribe raw audio bytes or JSON base64 audio with local Hex STT (`language`/`filename` params) |
| GET/POST | `/api/selfheal/status`, `/api/selfheal/run`, `/api/selfheal/last` | Read-only service health checks |
| GET | `/api/services` | Forced service probe |
| GET | `/api/docs?name=README\|CHANGELOG\|REBUILD-MAP\|device-map\|architecture\|gap-analysis` | Docs text |

Full clean-room comparison against the MCU / V3Code / iCode / Termux ecosystem:
[`docs/GAP-ANALYSIS.md`](docs/GAP-ANALYSIS.md) (also served at `/api/docs?name=gap-analysis`).
| GET | `/api/skydive/status`, `/api/skydive/observe` | Android Skydive adapter status and read-only phone screen observation |
| GET | `/api/fs/list?path=...` | Read-only file browser restricted to `/workspace/iron-jarvis` |

## Thinking Orbs

The official `@yogesharc/thinking-orbs@0.1.2` vanilla renderer
(`dist/orb-core.js`, `mountOrb`) is served at `/ui/vendor/orb-core.js` and used directly
in the HUD. Agent state from the server's state bus drives the orb:

| Stack state | Orb state |
|---|---|
| `idle` | `idle` |
| `working` | `working` |
| `reasoning` | `reasoning` |
| `searching` | `searching` |
| `compacting` | `compacting` |
| `webfetch` | `using` |
| `retrying` | `retrying` |
| `waiting` | `waiting` |
| `background` | `background` |

`POST /api/state` updates the bus and persists to `state/orb-state.json`. Chat requests
set `working` while in flight, then `idle` on success or `waiting` when the gateway is
unreachable.

## Agent profiles

Canonical profiles live in `agents/` and are symlinked into:

- `/root/.config/opencode/agents/{jarvis,tactical}.md`
- `/root/.larpcode/xdg/config/opencode/agents/{jarvis,tactical}.md`

Use JARVIS as the primary assistant; delegate security/monitoring work to the TACTICAL CORE
subagent. Both inherit the session model; no duplicate provider config is created.

## Local STT (Hex)

[Hex](https://github.com/anomalyco/hex) 3.9.1 is installed as the canonical local STT
provider. The Linux ARM64 artifact was verified against the release manifest
(size, SHA-256, and Ed25519 signature) before installation.

- **Binary:** `/usr/local/bin/hex` → `/workspace/iron-jarvis/runtime/hex/current/hex`
  (wrapper pins `HEX_APPLICATION_SUPPORT_DIR` and `XDG_CONFIG_HOME` to the stack runtime
  directory so it does not collide with larpcode XDG directories).
- **Model:** `Parakeet Unified English`
  (`runtime/hex/models/parakeet-unified-en-0.6b-Q8_0.gguf`, CPU inference).
- **Endpoints:** `GET /api/stt`, `POST /api/voice/transcribe` (raw audio bytes or JSON
  `audio_base64`/`audio_b64`/`audio`; optional `language`/`filename`).
- **Voice turn:** `POST /api/voice/turn` accepts audio when no text is present and returns
  the transcript with the chat reply.
- **CLI:** `iron-jarvis transcribe [--language CODE] FILE` (exit 4 on no speech).
- **HUD:** Voice page shows STT state/model and a local file-upload transcribe panel.
- **MCP:** `hex mcp` is registered as the local `hex` MCP server
  (`/usr/local/bin/hex mcp`) in the shared OpenCode/larpcode config, exposing read-only
  meeting transcript tools (`list_meetings`, `search_transcripts`, `get_transcript`,
  `get_meeting_notes`, `get_chapters`).

Transcription writes the request to a temporary file in `state/tmp/` and always deletes
it in a `finally` block; audio is never logged or retained. Audio larger than
`stt.max_audio_bytes` (10 MiB by default) is rejected with HTTP 413.

## Honest limitations

- **OmniRoute is the single model gateway** on `127.0.0.1:20128`. Its live state is
  reported by `/api/health`. When it is responsive, chat replies come from OmniRoute; if
  it is slow or unreachable, chat returns an explicit local-HUD degraded fallback and
  marks the orb `waiting`; it never pretends a model replied.
  No API key is bundled; the server reads `OMNIROUTE_API_KEY`,
  `/public/.omniroute-opencode.key`, or `config/omniroute.key` if present.
  Host-side recovery (from OmniRoute's `cli-serve` skill): run `omniroute restart`
  (or `omniroute serve --daemon`) where OmniRoute is installed, then verify with
  `omniroute health` or `curl http://127.0.0.1:20128/api/health`. The gateway process is
  outside PRoot, so the HUD cannot restart it itself.
- **Hex binary/model are pre-provisioned:** `scripts/install.sh` rewrites the wrapper and
  links configs, but does not download Hex or its 731,357,568-byte (~697.4 MiB) model. If `runtime/hex/` is
  missing, restore the verified signed Hex `3.9.1` binary and model first; `doctor`
  checks the CLI, model checksum, and STT endpoint.
- **Wake-watch mic feed** remains metadata-only by design: `/api/voice/wake-watch/feed-audio`
  only counts chunks/bytes and timestamps, and never stores or transcribes that stream.
  Local transcription is available for explicit audio uploads (`POST /api/voice/transcribe`),
  optional audio turns (`POST /api/voice/turn`), and the CLI.
- **Self-heal** is read-only diagnostics; it will not restart external services.
- Existing services were not stopped or deleted. The OpenCode bridge configs
  (`/root/.antigem_bridge/opencode/{opencode.json,mcp_servers.json}`) were
  repointed via symlink to the canonical larpcode bridge configs so both share
  one MCP endpoint (`http://127.0.0.1:33609/mcp`) and one credential; backups
  of the originals are in `state/backups/`. Running services pick this up on
  their next config reload/restart.
- Agent discovery verified live in both OpenCode `:39715` and larpcode `:33429`:
  `jarvis` (primary) and `tactical` (defensive register).
