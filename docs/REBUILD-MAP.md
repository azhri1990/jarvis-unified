# REBUILD-MAP — Iron JARVIS

If the HUD, launcher, profiles, or Hex wrapper need to be rebuilt or re-linked, run:

```bash
/workspace/iron-jarvis/scripts/install.sh
```

The script is idempotent and performs:

1. Ensures executable bits on `server.py`, `scripts/doctor.py`, `bin/iron-jarvis`,
   `scripts/install.sh`; creates `state/`, `logs/`, `docs/`, `ui/`.
2. Installs `@yogesharc/thinking-orbs@0.1.2` into `ui/node_modules` if missing.
3. Links `/usr/local/bin/iron-jarvis` → `/workspace/iron-jarvis/bin/iron-jarvis`.
4. Rewrites the `/usr/local/bin/hex` wrapper so Hex keeps its data/config under
   `runtime/hex/` (`HEX_APPLICATION_SUPPORT_DIR` + `XDG_CONFIG_HOME`), avoiding
   collisions with larpcode's XDG directories. It does **not** download Hex or its
   model; those must already exist under `runtime/hex/` (verified by `doctor`).
5. Reconciles the OpenCode bridge symlinks to the canonical larpcode MCP configs
   (backing up any regular file first), so both share one endpoint/credential.
6. Links canonical agent profiles into OpenCode and larpcode config directories.
7. Restarts the server on `127.0.0.1:8099` (stale/unresponsive PID is replaced).
8. Runs `scripts/doctor.py`, including drift checks for gitignore, changelog dedupe,
   agent/profile links, and MCP bridge symlink/config consistency.

## Canonical dedupe map

| Function | Canonical owner | Retired / alias |
|---|---|---|
| Model gateway | OmniRoute `127.0.0.1:20128` (`/api/health`, `/v1`) | plaintext copies in `.gga` and research notes (rotate keys; do not reuse) |
| Agent server | larpcode `127.0.0.1:33429` | OpenCode `:39715` kept as CLI/client server with separate credentials |
| MCP client config | `/root/.antigem_bridge/larpcode/{opencode.json,mcp_servers.json}` (`http://127.0.0.1:33609/mcp` + local `hex` stdio MCP) | `/root/.antigem_bridge/opencode/{opencode.json,mcp_servers.json}` are symlinks to the canonical files; old `:46159` endpoint retired; originals under `state/backups/` |
| Local STT | Hex `3.9.1` CLI at `/usr/local/bin/hex` → `runtime/hex/current/hex`, model `Parakeet Unified English` | `GET /api/stt`, `POST /api/voice/transcribe`, audio `POST /api/voice/turn`, `iron-jarvis transcribe` |
| Hex MCP | `hex mcp` local stdio server registered in both canonical configs | read-only meeting transcript tools (`list_meetings`, `search_transcripts`, `get_transcript`, `get_meeting_notes`, `get_chapters`) |
| Session DB | `/root/.larpcode/xdg/data/opencode/opencode.db` | legacy `/root/.local/share/opencode/opencode.db` (not deleted) |
| User-facing HUD | `/workspace/iron-jarvis` on `:8099` | APK `deck.agent.app` is the Android shell pointing at this HUD; all 48 APK `.html` routes served by the SPA |
| JARVIS server | `/workspace/iron-jarvis/server.py` | `~/agent-deck` was absent; this replaces it |
| TACTICAL CORE | `agents/tactical.md` subagent | no separate app/process |
| Iron Man | HUD visual language (`ui/hud.css`) | no separate codebase |
| Thinking Orbs | `@yogesharc/thinking-orbs` + `/ui/vendor/orb-core.js` | single state adapter in server `/api/state` |
| Termux env | `runtime/termux/env.sh` | source from Termux `.bashrc`; no duplicate secrets |
| Phone control | iCode agentd (`--port 0`, ephemeral) + MCP `:33609` | Termux:API only for Termux-local hooks |
| JARVIS reference repos | read-only on `/storage/emulated/0/Download/GitNomad` | not copied into the stack |
| OmniRoute source snapshots | read-only v3.8.50/v3.8.51 under `/storage/emulated/0/Download` | nested duplicate v3.8.50 clone is redundant; neither is the live gateway |
| Research corpus | read-only `/storage/emulated/0/Documents/opencode-catalog` | historical notes only; secret-bearing `research/openclaude.md` never copied/echoed |
| Android Control Plane | `/workspace/iron-jarvis/projects/android-control-plane` (imported from Termux) | shared-storage copy at `/storage/emulated/0/Download/android-control-plane` is an export; build caches/runtime state excluded |
| Skydive / Joyride | GitHub `fundotinc/joyride` shallow clone at `projects/joyride` (MIT, `main`), official `v0.1.30` APK verified by SHA-256 | gitignored as a separate upstream checkout; installed on device as `inc.fun.joyride` v0.1.30 (Skydive backend unavailable on account/region) |
| Freefall (open Skydive alt) | GitHub `walidboulanouar/freefall` shallow clone at `projects/freefall` (MIT, 47.5k stars) | gitignored upstream checkout; macOS 14+ / Windows+Linux preview, not an Android app |
| Open-Skydive | GitHub `Anil-matcha/open-skydive` shallow clone at `projects/open-skydive` (MIT, 5.1k stars) | gitignored upstream checkout; macOS voice-and-screen agent |
| Android Skydive runtime | `scripts/skydive_android.py` (`iron-jarvis skydive`) | stdlib MCP adapter implementing the open-skydive/freefall observe→plan→act contract on Android; no separate listener |
| Termux shell helper | `runtime/termux/bashrc` + `runtime/termux/env.sh` | no stored secrets; original Termux rootfs remains unreadable from PRoot |
| OpenCode CLI / larpcode CLI | `/root/.opencode/bin/opencode` v2.7.0, `/root/.larpcode/bin/larpcode` v1.1.1 | installed here; Termux `RUN_COMMAND` intents are not resolvable from iCode |

## Applied mobile skill rules

Deep `.md`/`SKILL.md` sweep of shared storage found these read-only sources (not copied;
their mobile paths stay canonical):

- `/storage/emulated/0/Download/GitNomad/assistants/amanimran786-jarvis-ai/.claude/skills/`
  — `jarvis-security.md`, `jarvis-testing.md`, `jarvis-voice.md`, `jarvis-packaging.md`,
  `jarvis-vault.md`.
- `/storage/emulated/0/Download/GitNomad/assistants/isair-jarvis/.claude/skills/`
  — `review-pr/SKILL.md`, `review-pr-ultra/SKILL.md`, `triage/SKILL.md`.
- `/storage/emulated/0/Download/workspace/.omni_clone/OmniRoute-release-v3.8.50/skills/`
  — 45 OmniRoute `SKILL.md` manifests + `README.md` (including `cli-serve`, `cli-health`,
  `omni-resilience`, `omni-mcp`, and `ponytail`).

| Applied rule | Stack enforcement |
|---|---|
| Jarvis security: no `shell=True`/`eval`/`exec`, validate paths, no secrets in logs | `scripts/doctor.py` static scan of Python/CLI files + `/api/fs/list?path=../../etc` traversal assertion; server keeps `shell=False` list args and local-only bind |
| Jarvis testing: prove the real failure/feature with runtime evidence | `doctor` checks live `/api/health`, STT readiness, Hex model checksum, docs buttons, and SPA routes |
| Jarvis voice: verify actual STT/status seam, never fake capability state | `doctor` requires STT endpoint ready + verified model; HUD voice status reads `/api/stt`; wake-watch feed stays metadata-only |
| Jarvis packaging: verify what is actually served, not source only | `doctor` verifies root/voice 200 + unknown route 404; all 48 APK `.html` routes remain unified SPA |
| Jarvis vault: targeted search, no bulk-load, no auto-commit secrets | Reference corpus read selectively; `state/` and `logs/` gitignored; legacy backups never echoed |
| OmniRoute `cli-serve` / `cli-health` / `omni-resilience` | Chat degraded fallback prints host recovery (`omniroute restart` / `omniroute serve --daemon`, then `omniroute health`); README/device-map document the same path |
| `ponytail` (simplest working solution) | Server remains stdlib-only; no new dependencies/abstractions added; docs merged into existing canonical files |

## Secret-bearing paths

`state/` (including `state/backups/` with old bearer-token configs) and `logs/` are
gitignored and must stay private (`state/backups/` is mode 0700 with 0600 files).
Never add credentials to `runtime/termux/env.sh` or docs; the env snippet only reads
an existing key file if present.

## Manual restart / logs

```bash
iron-jarvis restart
iron-jarvis logs
tail -f /workspace/iron-jarvis/logs/server.log
```
