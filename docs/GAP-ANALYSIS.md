# Gap Analysis — Unified Iron JARVIS vs MCU / V3Code / iCode / Termux Ecosystem

Research date: 2026-12-30. Sources fetched via GitHub API and raw READMEs (clean-room
comparison only; no code or assets copied from any referenced project).

## Reference set

| Project | Role in comparison |
| --- | --- |
| `HeavenFYouMissed/V3Code` (Apache-2.0) | AI code editor with persistent memory, Beast dual-engine retrieval, ACP host, Turbo Draft, Cyber Protection |
| `ankitjha67/JARVIS` (MIT) | MCU-JARVIS HUD lineage for the mobile reference screenshot; particle core, Desk, fast-path intents, T0–T3 safety |
| `eadmin2/jarvis_ai` (MIT) | Iron-Man voice HUD over Hermes Agent: streaming sentence TTS, approval cards, STOP, barge-in, holographic panels |
| `sam3gp8/jarvis-aio` (MIT) | MCU-inspired Home Assistant butler: Cognitive Core, Local Mind, goals, banter level, 3D residence, Kiosk |
| `jincocodev/openclaw-jarvis-ui` (ISC) | Three.js orb HUD: SSE system monitor, task board, memory timeline, skills browser, 6 themes, power-save |
| `Schnee111/shorekeeper-cascade-client` (MIT) | 3D Spectro Particle Orb, token-diff streaming, RFC 6464 audio telemetry |
| `mahueck/J.A.R.V.I.S.-Mk.-LV-AI-Assistant` (CC BY-NC 4.0) | PyQt6 Mk. LV holographic HUD, live theming, reactive waveform, skills |
| `opsonusdh/Termux-TUI` (MIT) | Jarvis cyan/green Termux TUI, plugin architecture |
| `diegosouzapw/OmniRoute` (MIT) | Canonical model gateway: 541 providers, 22 strategies, RTK+Caveman compression, circuit breakers |
| `GameZ` guide (`HM-dev3/GameZ`) | Honest telemetry, Edge Beacon & Command Dock UX (we took only in-app patterns) |

## What we already have (verified)

- **One canonical owner per function**, stdlib-only `server.py` on `:8099`, 111,308-byte (108.7 KiB) v3.2.0 pure
  framework Java APK `com.ironjarvis.deck` v2.1.0, no duplicate servers, sessions, repos,
  or credentials; 4/4 bridge symlinks deduped; `doctor.py` = OK (1 warning).
- **MCU HUD**: 3D Fibonacci-sphere particle constellation orb (280 dots, violet rim,
  constellation links, orbital rings, degree dial, core flare), 3-column tactical rails,
  corner-bracket panels, MK VII / MK LV theme toggle, mobile mic dock, native APK parity,
  Focus mode, honest `DeviceReport`.
- **V3Code-inspired core**: 4-tier persistent memory (pinned + use-ranked), local hybrid
  TF-IDF + lexical + path index (`/api/index`, `/api/context`), static Cyber Protection
  scan (`/api/cyber/scan`), review-before-save Drafts with backup, chat modes.
- **Desk / fast-path**: keyless Open-Meteo `/api/weather`, instant deterministic intents
  (`status`, `weather`, `time`, `brief`, `remember`, `recall`), `/api/briefing`.
- **Self-healing & guardrails**: `JarvisFsm` watchdog/telemetry, `/api/selfheal/run`,
  fix-connection, detached launcher adoption, secret-shaped write rejection, T0–T3
  `risk_tiers`, reviewable `/api/skills/evolve`, wake-audio metadata-only, zero telemetry,
  no clipboard reads, no system overlay, no self-modifying code.
- **Local STT**: Hex `3.9.1` + checksum-verified Parakeet Unified English, PCM16 WAV VAD.

## Differences & missing capabilities

### 1. Critical infrastructure gap — OmniRoute gateway down
`:20128` accepts TCP but times out on HTTP. Everything OmniRoute provides is therefore
unavailable: 541 providers, `auto` routing + 22 strategies, 4-tier fallback, RTK/Caveman
compression (15–95% token savings), circuit breakers, 129 MCP tools, memory/guardrails.
Our HUD degrades gracefully (local fallback + fast-path), but complex LLM work is blocked
until the Termux host restarts it with `bash /sdcard/Download/termux-config/jarvis_recover.sh`.

### 2. Code-editor / agentic IDE (vs V3Code)
| Missing | Impact | Notes |
| --- | --- | --- |
| Dual-engine embeddings + Tree-sitter chunks + LSP dependency graph + RRF (`Beast`) | Medium | Our `/api/index` is TF-IDF + lexical + path only; no semantic vectors or AST/LSP graph |
| Context Bridge (compiler diagnostics / type signatures) | Medium | Agents get file snippets, not live compiler truth |
| Compiler-validated multi-file Turbo Draft | Medium | Our `/api/draft` appends reviewable markdown notes with backup, not code diffs |
| ACP host / multi-agent switching mid-task | Low | We route `jarvis` / `tactical` through one gateway; no Claude/Codex/Copilot ACP host |
| Worktrees, parallel subagents, token wallet | Low | Avoided to stay single-owner and lightweight; iCode MCP supplies tools |

### 3. MCU HUD & conversation (vs ankitjha67, jarvis_ai, jarvis-aio, openclaw-jarvis-ui)
| Missing | Impact | Notes |
| --- | --- | --- |
| Streaming replies (SSE / token-diff) + sentence-by-sentence TTS | **High** | `/api/chat` buffers full reply before speaking; references start speaking mid-generation |
| `POST /api/stop` + interrupt-aware barge-in | **High** | We stop TTS on new mic capture, but no mid-request cancel / STOP button |
| Interactive T2/T3 approval cards (ALLOW/DENY) | **High** | Policy + confirm flags exist in API; no card UI in HUD or APK |
| Live event stream / activity audit with timestamps | Medium | PROCESSING LOG is a periodic summary, not SSE/WebSocket |
| Desk tasks / to-do / notes / calendar store | Medium | TIMELINE/GOALS rails show suggestions & pinned memories only |
| Undo stack + outcome verification | Medium | Backups exist for drafts; no unified last-50 undo or post-action verifier |
| HUD power-save mode (60→15 fps) | Low | APK Focus freezes orb; WebView canvas runs ~30 fps while visible |
| 6+ HSL themes, cinematic boot sequence, audio FFT visualizer | Low | We have 2 themes (MK VII / MK LV), synthetic speaking cadence, no boot animation |
| 3D residence / camera vision / holographic media panels / 3D globe | Out of scope | Requires Home Assistant, camera permissions, or heavy 3D engine |

### 4. Termux host (vs Termux-TUI / termux-api)
| Missing | Impact | Notes |
| --- | --- | --- |
| OmniRoute + server boot autostart & watchdog | **High** | Currently manual `jarvis_recover.sh` |
| `termux-api` sensor bridge (Wi-Fi / battery / toast / notifications) | Low | APK reads battery/temp natively; Termux CLI has no sensor commands |
| Textual TUI dashboard (Termux-TUI style) | Low | We have `iron-jarvis status/doctor/chat` CLI + MCU banner |

### 5. Where we are stronger
Zero telemetry, 111,308-byte (108.7 KiB) APK, stdlib server, single canonical owner per function, no
duplicate agents/DBs/credentials, local checksum-verified STT, secret guardrails,
clipboard never read, wake-audio metadata-only, deterministic offline fast-path,
review-before-save Evo, and `doctor.py` end-to-end verification.

## Status after v3.0.0 build (2026-12-30)

Closed the top four high-impact gaps clean-room, without duplicating owners:

| Former gap | Now live |
| --- | --- |
| Streaming replies + sentence TTS | `POST /api/chat/stream` (SSE `meta/delta/done/stopped`), HUD token-diff reader + `speechSynthesis`, APK `HttpApi.streamPost` |
| STOP / barge-in | `POST /api/stop` cancel registry, HUD ■ STOP button, APK ■ STOP button, `JarvisNative.stopStream()` |
| Approval cards + undo + audit | `/api/approvals`, `/api/approvals/respond`, `/api/undo` (file/memory/skill restore), `/api/audit` (500-line JSONL), HUD ALLOW/DENY card, APK dialogs |
| Live event bus + Desk tasks/notes | `/api/events` (SSE tick), `/api/desk` + tasks/notes CRUD, HUD TIMELINE with live task add/toggle |

Remaining gaps: **OmniRoute recovery** (host-side), V3Code Beast dual embeddings /
Context Bridge / Turbo Draft compiler-validated code diffs / ACP host, 6+ HSL themes,
cinematic boot, FFT audio visualizer, 3D residence/cameras, Termux boot autostart.

## Recommended next builds (safe, non-duplicative)

1. **Recover OmniRoute on the Termux host** — biggest single capability unlock.
2. **Optional retrieval upgrade** (Tree-sitter chunking / lightweight lexical+RRF, no extra DB).
3. **HUD power-save + cinematic boot + FFT visualizer** (visual polish, zero new services).
4. **Termux boot autostart + `termux-api` sensor bridge** (host-side, opt-in).
