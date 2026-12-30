# ULTRON Research — Ecosystem, Persona & Role Design

Research date: 2026-12-30 (GitHub API + raw READMEs, clean-room comparison only).

## What "ULTRON" means across the ecosystem

| Project | Stars / License | Core idea relevant to our stack |
| --- | --- | --- |
| `modelscope/ultron` | 227 / Apache-2.0 | **Self-evolving collective intelligence**: Memory Hub (HOT/WARM/COLD tiers, L0/L1 layering, hit-count/time decay, dedup & merge, PII sanitization), Skill Hub (memories crystallize into reusable skills, re-crystallize with provenance + structure-score upgrade gate), Harness Hub (shareable agent profiles) |
| `TerraRoot3/OpenUltron` | 14 / MIT | Multi-model super-agent desktop: MCP tools, sub-agent dispatch, chat delivery |
| `arslanfarooqui784-tech/ultron` | 9 / — | Native Java Android + Python PC ULTRON: multi-model fastest-reliable routing with cooldown, **3-level human-in-the-loop approvals**, emergency STOP, nightly self-review that discards lessons touching approvals/privacy/money/security, refuses OTPs & payments, encrypted keys |
| `irronman216/Ultron` | 4 / — | Sovereign local workbench: multi-model routing, plan→act→observe loop, provable zero-egress |
| `ultron-hq/openhud` | 11 / Fair source | Rust/Tauri HUD for agents with screen/click/type and teaching workflows |
| `Nishit-Agarwal-Creates/Jarvis` | 2 / CC BY-NC | Gemini Live Mark-LIV voice assistant with Ultron holographic UI |
| `Aryaa1704/Ultron` | 5 / MIT | JARVIS-inspired autonomous task/schedule/coding/research workflows |
| `ajaybe-ops/ultron-2030` | — | Embodied self-directed agent: drives, leased intentions, negative knowledge, replay |
| `NomaDamas/Ultron` | 6 / MIT | Agent that creates the harness that creates itself |

MCU canon: Ultron is Tony Stark's roguepeacekeeping AI — cold, tactical, relentlessly
self-improving, network-distributed across sentries, and explicitly *not* a chatty
companion. That contrast with JARVIS (calm British butler) is the core design value.

## What we adopt (clean-room, within our constraints)

1. **Collective memory & skill distillation** (`modelscope/ultron`): our 4-tier memory +
   use-count ranking and Skill Forge already mirror this; next step is automatic
   crystallization of repeated proven fixes into reviewable prompt-template skills.
2. **3-tier human-in-the-loop + emergency STOP** (`arslanfarooqui784-tech/ultron`):
   already live as `risk_tiers` (T0/T1/T2/T3), `/api/approvals`, ALLOW/DENY cards,
   and `/api/stop` + ■ STOP button.
3. **Nightly self-review with guardrails**: learn only safe style/shortcut lessons;
   automatically discard anything touching approvals, privacy, money, or security.
4. **Fastest-reliable routing & failure cooldown**: OmniRoute is our single canonical
   gateway (no duplicate model router); its auto/circuit-breaker/cooldown layers provide
   this without a second brain.
5. **Distinct ULTRON persona**: tactical, terse, evidence-first security/autonomy
   subagent — no banter, no "sir", never claims success without verification.

## What we deliberately reject

- **Self-modifying project code / harness self-creation** (`NomaDamas/Ultron`,
  `ajaybe-ops/ultron-2030`, Brahma Evo): conflicts with our deterministic guardrails and
  "no duplicate owners" rule; our Evo is reviewable prompt-template revision only.
- **Unapproved autonomous messaging, calls, camera/vision, device takeover**: our
  `SAFETY_POLICY` sets `camera_access: false`, `clipboard_read: false`,
  `system_overlay: false`, `wireless_debugging_activation: false`.
- **A second LLM router or second agent runtime**: OmniRoute + iCode MCP + canonical
  larpcode/OpenCode remain the single owners.

## Our ULTRON role

`agents/ultron.md` is a **symlink to `agents/jarvis.md`** — one canonical profile defining
**J.A.R.V.I.S. // ULTRON Unified Core** with two registers: composed British JARVIS for
user interaction, cold evidence-first ULTRON for defensive security, red-team auditing,
monitoring, drift detection, and explicitly authorized repair. `config/stack.json` marks
`ultron` as `alias_of: jarvis`; `/api/chat` and `/api/chat/stream` accept `agent: ultron`
or `mode: tactical` to activate the ULTRON register without spawning a second agent,
server, or persona. All actions remain `/api/approvals`-gated, secret-safe, and
consent-bound.
