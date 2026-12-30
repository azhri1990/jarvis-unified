# Architecture — Iron JARVIS

## Android client (`projects/jarvis-apk`)

`com.ironjarvis.deck` (v2.0.0, versionCode 5, installed & verified) is the canonical
rebuilt APK: native Deck/Chat/Voice/System
tabs plus a lazily-created, persistent WebView HUD tab. `JarvisFsm` is the single
deterministic event-driven MCU core (legal transitions, watchdog, bounded trace, telemetry);
`McuHudView` renders the Mark VII / Mark LV arc-reactor HUD with real audio-level spectrum
and waveform. Native tabs poll `/api/status` (5 s) and `/api/health` (15 s) only while
foregrounded with 60 s idle backoff; voice capture produces PCM16 WAV for local Hex STT
(`/api/voice/turn`, `/api/voice/transcribe`) and replies use `Locale.UK` TTS with a
self-echo guard. `DeckBridge`, `DeckNative` and `JarvisNative` expose the legacy bridge
surface plus MCU telemetry/theming, persistent memory, and Skill Forge; `agentdeck://`,
`jarvis://` and `mcu://` deep links route to recovery and core actions. `server.py` owns
guarded `state/memory.json` and `state/skills.json` (prompt templates only, no code
execution; credential-shaped writes rejected with 400). Memory is tiered (`short`, `working`,
`long`, `semantic`) with pinned facts and use-count ranking; `/api/briefing` produces a
deterministic, honest context briefing and `/api/policy` publishes safety guarantees.
`POST /api/skills/evolve` offers reviewable prompt revisions requiring `confirm=true`.
`mcu_core.py` adds a V3Code-inspired local hybrid semantic index (`/api/index`,
`/api/context`), static cyber scan (`/api/cyber/scan`), and review-before-save drafts
(`/api/draft`); `/api/stack/map` publishes the canonical V3Code · iCode · Termux owner
map. The HUD (`ui/hud.css?v=2.0.0`) carries the Mark VII / Mark LV arc-reactor skin.
The older `deck.agent.app` remains installed with its own signature and is not overwritten.

```
                    ┌──────────────────────────────────────┐
                    │        JARVIS Android Shell          │
                    │ com.ironjarvis.deck (native + HUD)   │
                    │ deck.agent.app (legacy, coexisting)  │
                    └───────────────┬──────────────────────┘
                                    │ http://127.0.0.1:8099
                                    ▼
                    ┌──────────────────────────────────────┐
                    │   /workspace/iron-jarvis/server.py   │
                    │  HUD · state bus · wake feed sink    │
                    │  chat proxy · health · selfheal      │
                    └───────┬───────────────┬──────────────┘
                            │               │
             ┌──────────────┘               └────────────────┐
             ▼                                               ▼
  ┌─────────────────────┐                        ┌─────────────────────┐
  │  Thinking Orbs UI   │                        │   OmniRoute :20128  │
  │ @yogesharc v0.1.2   │                        │  single model GW    │
  └─────────────────────┘                        └─────────────────────┘
             ▲                                               ▲
             │ state bus (/api/state)                        │ /v1/chat/completions
             │                                               │
  ┌──────────┴──────────┐                        ┌───────────┴─────────┐
  │ agents/jarvis.md    │                        │ agents/tactical.md    │
  │ primary assistant   │                        │ security subagent   │
  └─────────────────────┘                        └─────────────────────┘
             │                                               │
             └───────────────┬───────────────────────────────┘
                             ▼
  ┌──────────────────────────────────────────────────────────────────┐
  │  larpcode :33429 (canonical agent server)                        │
  │  OpenCode :39715 (CLI/client)  ·  iCode MCP :33609               │
  │  iCode agentd (--port 0, ephemeral · phone/MCP plane)              │
  │  Hex MCP (local stdio) → recorded meetings (read-only)           │
  └──────────────────────────────────────────────────────────────────┘
             ▲
             │ POST /api/voice/transcribe · audio /api/voice/turn
  ┌──────────┴───────────────────────────────────────────────────────┐
  │  Hex 3.9.1 local STT (CPU · Parakeet Unified English)            │
  │  /usr/local/bin/hex → runtime/hex/current/hex · temp file deleted│
  └──────────────────────────────────────────────────────────────────┘
```

## Android Skydive adapter (reverse-engineered contract)

The portable core of `Anil-matcha/open-skydive` and `walidboulanouar/freefall` is a
client↔brain `observe → plan → act` loop over `/v1/session` (modes: `dry-run`,
`background`, `drive`, `guide`; capabilities: `ax.query`, `ax.elements`, `live`,
`voice.out`, `draw`). `scripts/skydive_android.py` (`iron-jarvis skydive`) implements
that contract on Android without macOS/Windows APIs:

| Skydive capability | Android owner in this stack |
|---|---|
| `ax.query` / `ax.elements` | iCode MCP `phone_screen` / `phone_look` (Set-of-Mark numbered elements) |
| `WireCommand` tap/type/key/scroll | allowlisted `phone_tap`, `phone_type`, `phone_fill`, `phone_key`, `phone_scroll`, `phone_drag`, `phone_actions` |
| `live` | `phone_screen` / `phone_foreground` polling via `:33609/mcp` |
| `voice.out` / `say` | J.A.R.V.I.S. voice identity (`en-GB`, spoken replies `InBubble`) + HUD chat |
| `drive` / `guide` / `dry-run` | default `dry-run`; `--execute` required for any mutating action; destructive tools excluded |

Reads the canonical iCode MCP credential from `/root/.antigem_bridge/larpcode/mcp_servers.json`
without printing it. Verified live: `status`, `observe`, and `act phone_foreground` all
return real device data; planning uses `/api/chat` via OmniRoute and degrades safely when
the gateway is unresponsive.

## Recovery ladder and skill safeguards

1. **Gateway unresponsive** — HUD `/api/health` reports `omniroute: unresponsive`, chat
   falls back locally and prints the recovery hint. On the host/Termux side:
   `omniroute restart` (or `omniroute serve --daemon`) → `omniroute health`.
2. **Runtime drift** — `iron-jarvis doctor` re-verifies services, Hex STT/model checksum,
   docs buttons, SPA packaging routes, path-traversal blocking, and static Python
   security patterns.
3. **State/secret safety** — `state/`, `logs/`, `runtime/hex/`, `ui/node_modules/` stay
   gitignored; wake-watch stays metadata-only; no secrets are logged or baked into docs.

Skill sources and enforcement mapping live in `docs/REBUILD-MAP.md`; mobile skill
manifests remain read-only in shared storage rather than duplicated into the stack.

## Responsibilities

- **JARVIS** — user-facing assistant, HUD, chat, wake/voice surface.
- **TACTICAL CORE** — security/autonomy subagent profile; no separate runtime.
- **Iron Man** — HUD visual style only (cyan/gold glass panels, reticles, scanlines).
- **Thinking Orbs** — visual agent-state indicator; state bus maps stack states to orb states.
- **Termux** — Android terminal host; `runtime/termux/env.sh` provides CLI helpers without secrets.
- **OpenCode/larpcode** — agent runtime; larpcode is canonical, OpenCode kept as CLI/client.
- **iCode** — PRoot runtime, phone-control/MCP plane.
- **OmniRoute** — one model gateway and key path.
- **Hex** — canonical local STT provider (transcription + read-only meeting MCP). Wake-watch
  microphone chunks stay metadata-only; only explicit uploads/turns are transcribed, via a
  temp file that is deleted immediately.
