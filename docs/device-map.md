# Device / Service Map — Iron JARVIS

Canonical map for ports, paths, APK compatibility, and the mobile host. Ownership/dedupe
decisions live in `docs/REBUILD-MAP.md`; architecture responsibilities live in
`docs/ARCHITECTURE.md`.

## Stack ports

| Port | Service | Owner | Notes |
|---:|---|---|---|
| 8099 | Iron JARVIS HUD/API | `/workspace/iron-jarvis/server.py` | JARVIS APK default `http://127.0.0.1:8099/` |
| 20128 | OmniRoute | existing `127.0.0.1:20128` | single model gateway; `/v1/chat/completions` |
| ephemeral | iCode agentd | `/usr/local/bin/icode-agentd --port 0` | phone/MCP control plane (no fixed port) |
| 33609 | iCode MCP | existing service | canonical MCP endpoint (`/mcp`); re-bound from `:33427` on iCode restart |
| dynamic | larpcode server | `/root/.larpcode/bin/larpcode serve` | canonical agent runtime; live loopback port discovered via `/proc` `process_match` (`["larpcode","serve"]`), configured fallback `:33429` (currently `:40089`) |
| dynamic | OpenCode server | `/root/.opencode/bin/opencode serve` | CLI/client server; live port discovered via `process_match` (`["opencode","serve"]`), configured fallback `:39715` (currently `:42289`) |
| 20129–20130 | OmniRoute aux | existing | untouched |

### Other localhost listeners observed during deep scan

A full 1–65535 loopback scan found transient CLI/IPC ports plus persistent non-stack
listeners left untouched: `13420` and `49374` (OpenCode-family Basic-auth web/API children),
`34521` (Go HTTP endpoint returning 404), `5037`/`5555` (ADB), `8788`/`8790` (non-HTTP),
and per-process wireproxy egress ports. None are owned or proxied by this stack; the
canonical stack listeners remain the six ports above.

## Key paths

- Stack root: `/workspace/iron-jarvis`
- Config: `/workspace/iron-jarvis/config/stack.json`
- Agents: `/workspace/iron-jarvis/agents/{jarvis,tactical}.md`
- Symlinked profiles:
  - `/root/.config/opencode/agents/{jarvis,tactical}.md`
  - `/root/.larpcode/xdg/config/opencode/agents/{jarvis,tactical}.md`
- Canonical MCP configs: `/root/.antigem_bridge/larpcode/{opencode.json,mcp_servers.json}`
- Deduplicated bridge symlinks: `/root/.antigem_bridge/opencode/{opencode.json,mcp_servers.json}`
- HUD: `/workspace/iron-jarvis/ui/`
- Thinking Orbs package: `/workspace/iron-jarvis/ui/node_modules/@yogesharc/thinking-orbs` (v0.1.2)
- Served bundle: `http://127.0.0.1:8099/ui/vendor/orb-core.js`
- State: `/workspace/iron-jarvis/state/orb-state.json`, `selfheal.json`
- Logs: `/workspace/iron-jarvis/logs/server.log`
- Termux host config: `/storage/emulated/0/Download/termux-config/.bashrc` (Termux-native;
  PRoot helper is `runtime/termux/env.sh`; neither contains a stored API key)

## APK compatibility

APK: `/storage/emulated/0/Download/jarvis-v0.5.0-900.apk` (`deck.agent.app`, JARVIS v0.5.0)

APIs the APK calls (all served by this stack):

- `/api/health`
- `/api/voice/wake-watch` and `/api/voice/wake-watch/feed-audio` (metadata-only)
- `/api/selfheal/status` and `/api/selfheal/last`
- `/api/docs?name=README|CHANGELOG|REBUILD-MAP|device-map|architecture`

All 48 `.html` routes referenced in the APK's `classes.dex` return the unified HUD SPA
(`SPA_PAGES` in `server.py`; unknown pages remain 404). Stack extensions (`/api/stt`,
`/api/voice/transcribe`, audio `/api/voice/turn`) are documented in `README.md`.

## Environment facts

- iCode runs in PRoot Ubuntu 24.04 (not Termux rootfs); Termux is installed separately
  and can run its own native OpenCode build.
- Shared storage: `/storage/emulated/0`.
- JARVIS APK is not installed by this stack; install it manually when desired.
- Do not copy secrets into this project. Credentials are referenced via environment/key path only.
- PRoot cannot read `/proc/net/tcp`; listener discovery uses service probes and loopback scans.

## Mobile deep-dive snapshot (2026-12-30, read-only)

### Hardware and runtime

- Honor device running Android 14-based kernel `6.1.157-android14-11` (aarch64),
  Snapdragon SoC ID `640`, 8 CPU cores, ~11.2 GB RAM.
- Display `1200x2640 @ 60Hz`; storage 460 GB with ~45 GB free (91% used).
- iCode `1.4.0` (`dev.icode.mobile`) was the foreground app during both passes; Android
  `/data` is f2fs and `/storage/emulated/0` is FUSE. PRoot uid 0 is not Android root.
- Stack footprint: ~826 MB (mostly Hex runtime/model).
- Latest device state: battery 94% charging via AC at 39.0 °C, power-save off, screen on
  and unlocked, brightness 88%, auto-brightness off, auto-rotate off, ringer vibrate,
  ring/notification volume 0%, call 6%, music/alarm 81%, Wi-Fi on, airplane off.

### Phone control and permissions

- Phone Control service: **on**; Shizuku-Next `14.0.48-next`: **ready**.
- All policy tiers: `notify` (foreground, packages, launch, clipboard, settings,
  notifications, media, UI observation/interaction, package management).
- Notification access: **active**, listener connected, active-only scope; **11 active
  notifications** at check. Bodies/titles were not read or logged.
- Media permissions: full for images, video, and audio; 0 persisted SAF documents.
- `WRITE_SETTINGS`: **not granted** — HUD/API brightness and auto-rotate writes are
  blocked; use Settings or grant the permission to enable them.

### Stack-relevant apps and duplicates

- Canonical stack apps: iCode `1.4.0`, Shizuku-Next `14.0.48-next`, Termux `0.118.3` +
  Termux:API `0.54.1` + Termux:Tasker `0.9.0` + Termux:Widget `0.15.0`, Termux Hub `3.2.4`.
- **OpenCode duplicate identity:** native `OpenCode` (`ai.opencode.mobilecode` v0.9.2,
  Play Store, `ai.opencode.app.MainActivity`) is canonical; Chrome WebAPK
  `org.chromium.webapk.ac0a31e717339d496_v2` is a second OpenCode launcher for the same
  web app. Android's uninstall confirmation was opened but did not complete and the
  package re-verified as still installed (`installed=true`, versionCode 2); remove it
  manually in Android settings/app info when convenient.
- JARVIS APK (`deck.agent.app`) is **installed** (`jarvis-v0.5.0-900.apk`, v0.5.0 /
  code 900, `deck.agent.app.MainActivity`) and pointed at `http://127.0.0.1:8099/`.
  Live HUD verified in-app: `IRON JARVIS · UNIFIED STACK · 127.0.0.1:8099`, Hex STT
  ready, Thinking Orbs showing `WAITING` only while OmniRoute is unresponsive.
- Active notification metadata showed Termux + Termux:API with tag `opencode-idle`,
  and the phone foreground showed an active Termux session running the Termux-native
  OpenCode CLI (`smart-fast OmniRoute`). This is a live user session/client sharing the
  same OmniRoute gateway, not a second model gateway; it was left untouched. Termux's
  native rootfs (`/data/data/com.termux`) is not visible from PRoot, so that session
  cannot be inspected, merged, or stopped from this stack.
- Termux:Tasker is installed, but no Tasker main app is visible in the package catalog;
  visibility remains filtered by Android 11+ `<queries>` (not a complete system list).

### Skydive / Joyride (2026-12-30)

- GitHub search for `skydive` found two distinct families: the Go network analyzer
  `skydive-project/skydive` (3.4k stars) and the newer voice-and-screen computer-use
  agent family (`Anil-matcha/open-skydive`, `MiG-NJU/MiniSkydive`, `Valen-Team/open-skydive`,
  `walidboulanouar/freefall`, `JuanQuenga/skydive-ios`, `fundotinc/joyride`).
- `fundotinc/joyride` is described as “Skydive foreground prototype for stock Android”
  (Kotlin, 1.1k stars). The local `joyride-v0.1.30.apk` (21 MB) was installed and
  verified as `inc.fun.joyride` v0.1.30 (31), launcher `inc.fun.joyride.MainActivity`.
  Onboarding screen is awaiting user interaction.

### Follow-ups

1. Remove the duplicate Chrome OpenCode WebAPK manually (keep native `ai.opencode.mobilecode`).
2. Decide whether the live Termux-native OpenCode CLI session is still desired; if not,
   exit it in Termux since PRoot OpenCode/larpcode are the canonical agent services.
3. Install the JARVIS APK for the native shell + microphone wake feed.
4. Grant `WRITE_SETTINGS` to iCode if HUD brightness/rotation controls are needed.
5. Watch thermals during CPU Hex inference while charging (~39–41 °C baseline) and keep
   storage headroom above the current ~45 GB free.

## Broad source inventory (2026-12-30, read-only sweep)

These are reference/research artifacts only; none are runtime owners or copied into the
stack. Canonical ownership remains the table in `docs/REBUILD-MAP.md`.

### Local research and source snapshots

- Mobile `.md`/`SKILL.md` sweep found three skill collections (all read-only):
  - `/storage/emulated/0/Download/GitNomad/assistants/amanimran786-jarvis-ai/.claude/skills/`
    — 5 Jarvis domain skills (security, testing, voice, packaging, vault).
  - `/storage/emulated/0/Download/GitNomad/assistants/isair-jarvis/.claude/skills/`
    — 3 review/triage skills (`review-pr`, `review-pr-ultra`, `triage`).
  - `/storage/emulated/0/Download/workspace/.omni_clone/OmniRoute-release-v3.8.50/skills/`
    — 45 OmniRoute `SKILL.md` manifests + `README.md` (plus an identical nested copy
    under `workspace/workspace/.omni_clone/...`; `Download/Operit/skills/` is empty).
  Application mapping is in `docs/REBUILD-MAP.md`; nothing was copied into the stack.
- `/storage/emulated/0/Documents/opencode-catalog` — prior phone research corpus:
  `CATALOG.md` (1,117 catalog entries), `MOBILE-USEFUL.md`, `SEARCHED.md`, and
  `research/*.md`. Written for an earlier Android 16 / MagicOS / Alpine-Acode setup, so
  treat model/provider/port notes as historical, not current state. `research/openclaude.md`
  contains secret-bearing material and was not copied or echoed; rotate any exposed key.
- OmniRoute source snapshots in shared storage: v3.8.50 under
  `/storage/emulated/0/Download/workspace/.omni_clone/OmniRoute-release-v3.8.50` and
  v3.8.51 under `/storage/emulated/0/Download/v3.8.51 source code/diegosouzapw-OmniRoute-770faa7`.
  A second nested copy of the v3.8.50 tree exists at
  `/storage/emulated/0/Download/workspace/workspace/.omni_clone/OmniRoute-release-v3.8.50`
  and is redundant reference material; none of these snapshots is the live gateway.
- Upstream lineage (from local research + web): MIT-licensed OmniRoute is a TypeScript
  fork of 9Router, itself a JS port of Go `CLIProxyAPI`; one OpenAI-compatible endpoint
  on `:20128/v1`, ports `20129–20130` auxiliary. Repo:
  `https://github.com/diegosouzapw/OmniRoute`.
- GitNomad reference repos at `/storage/emulated/0/Download/GitNomad` (read-only; sparse
  submodule checkout): `isair/jarvis`, `RehanIlyas-dev/JARVIS`, `amanimran786/jarvis-ai`,
  `Aryan-0001/Jarvis-AI`, `lxsang/jarvis`, `marshaltang/off-grid-mobile-ai`. Not linked
  to the Unity/JARVIS stack.
- APK catalog in `/storage/emulated/0/Download` (depth 1): 175 `agent-deck*.apk` builds
  plus `jarvis-v0.5.0-900.apk` (the canonical compatibility target), latest AgentDeck
  `agent-deck-v0.4.489-888.apk`. None are installed; the JARVIS APK remains the manual
  install artifact.
- Session database: `/root/.larpcode/xdg/data/opencode/opencode.db` is canonical and
  holds the related sessions (`Deep mining iCode capabilities`, `Phone screen contents`,
  `IP probe`, `Deep search of phone data`, `Useful things on mobile`,
  `Deep and broad mobile inspection`) across `/workspace` and `/root` projects. The legacy
  `/root/.local/share/opencode/opencode.db` is a 4 KB placeholder with one untitled
  session and is not canonical.
- Termux config: `/storage/emulated/0/Download/termux-config/.bashrc` defines only
  `OMNIROUTE_API_KEY` read from a local key file plus `omni-status`, `omni-models`, and
  `omni-chat` helpers; no secrets are stored there. Termux's private rootfs
  (`/data/data/com.termux`) remains unreadable from PRoot.

### Web references confirmed

- OmniRoute: `https://github.com/diegosouzapw/OmniRoute` (also `decolua/9router`,
  `router-for-me/CLIProxyAPI`).
- OpenCode PTY API: `GET /api/pty/{ptyID}/connect` (WebSocket stream) and
  `POST /api/pty` create session; see `https://opencode.ai/docs/build/api` and
  `https://dev.opencode.ai/v2/docs/api/pty/v2-pty-connect`.
- Hex local dictation/STT: `https://github.com/anomalyco/hex` (v3.9.1, Parakeet on-device).
- Termux `RUN_COMMAND`: requires `com.termux.permission.RUN_COMMAND` and Termux
  `allow-external-apps`; arguments are a `String[]` extra. iCode's launch tool cannot send
  `string[]`, so the safe automation channel remains unavailable.
- Thinking Orbs: `https://github.com/yogesharc/thinking-orbs` (MIT).

### Imported Termux / OpenCode assets (2026-12-30)

- `projects/android-control-plane` — imported from the shared-storage export of the
  Termux project (23 source/config/contract files plus `dist/android-control-plane-debug.apk`,
  32.9 MB). Build caches (`.gradle/`, `build/`, `state/`) were excluded.
- Gate 1 lean audit (`GATE1_AUDIT.md`) and runner (`gate1_and_bridge.sh`) imported with the
  project. Gate 1 was applied in Termux via `/bridge/exec` with backups under
  `~/.config/opencode/gate1-backup-*` (15 non-essential MCP servers disabled; plugins
  reduced to 2; `allow_fallback` and combos untouched).
- `runtime/termux/bashrc` — copy of the Termux `.bashrc` helper (no secrets).
- Installed CLI runtimes verified here: `/root/.opencode/bin/opencode` v2.7.0 and
  `/root/.larpcode/bin/larpcode` v1.1.1.
- Bridge `:8788/bridge/health` verified live during Gate 5 (`status: ok`, Termux,
  4 tmux sessions, 1 PTY); PTY WebSocket verified with an isolated `jarvis_verify`
  session (`JARVIS_PTY_OK`), then deleted. Debug APK (`dev.icode.controlplane` v0.1.0)
  installed on device; app foreground check was inconclusive (did not stay in foreground).
- Bridge later became unresponsive again; no PRoot-side restart is available.

### Sources unavailable / unverifiable

- Notion and local-corpus OmniRoute MCP endpoints returned `No MCP server at this address`.
- Hex meetings/transcripts are empty (no stored meetings).
- Termux-native `android-control-plane` source and active build are inside Termux's private
  rootfs; PRoot can only observe notification/foreground metadata, not inspect or control
  that session. At the latest sweep iCode was foreground, Termux had an ongoing process
  notification (7 active notifications total, no `opencode-idle` tag visible), and the
  native build state could not be verified from PRoot.

### Gateway observation during sweep

OmniRoute intermittently accepts TCP on `20128` while HTTP `/api/health` times out; at
the end of the sweep it was unresponsive, HUD `/api/health?force=1` reported
`degraded: true` with `omniroute: unresponsive`, and `/api/chat` returned its graceful
local fallback instead of a model reply. No OmniRoute process is visible in PRoot, so it
cannot be restarted from this stack; recovery must happen on the Termux/host side.
