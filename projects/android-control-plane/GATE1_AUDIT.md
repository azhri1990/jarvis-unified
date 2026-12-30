# Gate 1 — Lean Routing / MCP / Context Audit (single-repo edits)

Scope: minimize latency + context bloat for single-repo edits on Termux. Recommendation only; no config changes applied (awaiting Gate 1 confirmation).

## MCP servers (21 wired) — keep vs disable by default

Keep (essential for single-repo edits):
- `omniroute` — core model routing gateway.
- `git` — local git ops (status/diff/commit).
- `github` — only if the repo has a remote PR/issue workflow; otherwise disable.
- `context7` — current library docs; high value but heavy; enable per-task.
- `memory` — lightweight cross-session recall; keep if used.
- `sequential-thinking` — reasoning aid; lightweight; keep.

Disable by default (enable on demand):
- `upstar` — repo trending/momentum; unrelated to edits.
- `godot` — game-engine only.
- `gitlab` — only for GitLab-hosted repos.
- `deepwiki` — external repo wiki; heavy; on-demand.
- `chrome-devtools` — browser automation; heavy; on-demand.
- `gitdiagram` — diagram generation; on-demand.
- `zword` — binary analysis; on-demand.
- `playwright` — browser E2E; on-demand.
- `coderabbit` — hosted review; on-demand (prefer local OwnCoderabbit).
- `fetch` — web fetch; on-demand (agent-reach covers platforms).
- `pdfctx` — PDF/DOCX parsing; on-demand.
- `adb-mcp` — device bridge; on-demand.
- `fdb` — data-broker (unrelated to dev).
- `docsy` — docs search; overlaps context7; on-demand.
- `agent-deck` — separate service UI; on-demand.

## Plugins (5)
- `omniroute-live` — KEEP (core routing, usableOnly/toolsOnly).
- `zenox` — optional orchestration; disable if not using (heavy agent prompts).
- `@alvarolorentedev/opencode-flowgraph` — optional flowgraph; disable if not running flows.
- `opencode-auto-resume` — optional; disable if not needed.
- `auq` — unknown usage; verify before disabling.

## Agent roster
Standing 7 (oracle, librarian, explorer, ui-planner, inspector, installer, local-reviewer) + execsa. For single-repo edits, default to:
- `explorer` (locate), `local-fixer` (apply), `inspector` (verify).
Disable heavy specialists (security-auditor, blockchain, drupal, etc.) unless task requires them.

## Combos / routing
- Keep `allow_fallback: false` on wrapper (already).
- Keep verified keyless lanes ahead of paid/stubbed: `free-unlimited` -> `auto/best-fast` / `aihorde-gemma` / local backends.
- Exclude Copilot/subscription routes from default active combos (quota-gated).
- Keep `pln/openai-fast` strictly after `kg/kilo-auto/free` in priority combos.

## Context hygiene
- Load vault-* skills on demand only; keep active skills lean (~20).
- Use `strategic-compact` at phase boundaries for long sessions.
- Prefer deterministic scripts (device-sweep, agent-reach) for data collection.

## Estimated impact
Disabling ~12 non-essential MCP servers + 3 optional plugins reduces tool-list tokens and startup latency for single-repo edits; re-enable per task via opencode.json (mcp.servers.<name>.enabled or comment-out). No changes applied pending confirmation.
