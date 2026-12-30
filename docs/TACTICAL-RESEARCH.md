# Tactical Register Research — Ecosystem, Persona & Role Design

Research date: 2026-12-30 (GitHub API + raw READMEs, clean-room comparison only).

## Ecosystem patterns relevant to our stack

| Pattern | Example | Core idea relevant to our stack |
| --- | --- | --- |
| Self-evolving collective intelligence | ModelScope Apache-2.0 project (227★) | Memory Hub (HOT/WARM/COLD tiers, L0/L1 layering, hit-count/time decay, dedup & merge, PII sanitization), Skill Hub (memories crystallize into reusable skills, re-crystallize with provenance + structure-score upgrade gate), Harness Hub (shareable agent profiles) |
| Multi-model super-agent desktop | MIT project (14★) | MCP tools, sub-agent dispatch, chat delivery |
| Native Android + PC defensive agent | 9★ project | Multi-model fastest-reliable routing with cooldown, **3-level human-in-the-loop approvals**, emergency STOP, nightly self-review that discards lessons touching approvals/privacy/money/security, refuses OTPs & payments, encrypted keys |
| Sovereign local workbench | 4★ project | Multi-model routing, plan→act→observe loop, provable zero-egress |
| Agent HUD | Fair-source Rust/Tauri project (11★) | HUD for agents with screen/click/type and teaching workflows |
| Gemini Live voice assistant | CC BY-NC JARVIS project (2★) | Holographic tactical UI for live voice |
| Autonomous workflow agent | MIT project (5★) | Task/schedule/coding/research workflows |
| Embodied self-directed agent | research project | Drives, leased intentions, negative knowledge, replay |
| Self-creating harness | MIT project (6★) | Agent that creates the harness that creates itself |

MCU canon contrast: a cold, tactical, relentlessly self-improving, network-distributed
peacekeeping intelligence — explicitly *not* a chatty companion. That contrast with
JARVIS (calm British butler) is the core design value of our second register.

## What we adopt (clean-room, within our constraints)

1. **Collective memory & skill distillation**: our 4-tier memory + use-count ranking and
   Skill Forge already mirror this; next step is automatic crystallization of repeated
   proven fixes into reviewable prompt-template skills.
2. **3-tier human-in-the-loop + emergency STOP**: already live as `risk_tiers`
   (T0/T1/T2/T3), `/api/approvals`, ALLOW/DENY cards, and `/api/stop` + ■ STOP button.
3. **Nightly self-review with guardrails**: learn only safe style/shortcut lessons;
   automatically discard anything touching approvals, privacy, money, or security.
4. **Fastest-reliable routing & failure cooldown**: OmniRoute is our single canonical
   gateway (no duplicate model router); its auto/circuit-breaker/cooldown layers provide
   this without a second brain.
5. **Distinct Tactical Register**: cold, terse, evidence-first defensive security and
   authorized-repair persona — no banter, no "sir", never claims success without proof.

## What we deliberately reject

- **Self-modifying project code / harness self-creation**: conflicts with our
  deterministic guardrails and "no duplicate owners" rule; our Evo is reviewable
  prompt-template revision only.
- **Unapproved autonomous messaging, calls, camera/vision, device takeover**: our
  `SAFETY_POLICY` sets `camera_access: false`, `clipboard_read: false`,
  `system_overlay: false`, `wireless_debugging_activation: false`.
- **A second LLM router or second agent runtime**: OmniRoute + iCode MCP + canonical
  larpcode/OpenCode remain the single owners.

## Our tactical role

`agents/tactical.md` is a **symlink to `agents/jarvis.md`** — one canonical profile defining
**J.A.R.V.I.S. UNIFIED CORE** with two registers: composed British JARVIS for
user interaction, cold evidence-first Tactical Register for defensive security, red-team
auditing, monitoring, drift detection, and explicitly authorized repair. `config/stack.json`
marks `tactical` as `alias_of: jarvis`; `/api/chat` and `/api/chat/stream` accept
`agent: tactical` or `mode: tactical` to activate the defensive register without spawning a
second agent, server, or persona. All actions remain `/api/approvals`-gated, secret-safe,
and consent-bound.
