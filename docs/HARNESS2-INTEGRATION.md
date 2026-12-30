# Harness² Integration — Guarded Propose–Probe–Compose Skill Evolution

Engine: `/api/skills/evolve` in `server.py` (`skills_evolve`, `_ppc_probe`).
Inspired by `google-research/harness2` (Apache-2.0, installed under `projects/harness2`,
demo verified: `harness2-demo --k 1` → 2 tasks completed, 0 failed). Clean-room
implementation; **no second agent runtime, no code generation, no code execution**.

## Pipeline (single owner)

1. **Propose** (`k = 1..3`, default 2): generate `k` general and `k` domain-specific
   prompt-template candidate revisions from the instruction.
2. **Probe**: deterministic local evidence per candidate — guardrail safety, base-prompt
   retention, instruction-token relevance, conciseness, line deduplication. No model call,
   no shell, no eval/exec; score `0..1` with explicit component values returned.
3. **Compose**: adopt the strongest surviving general + domain candidate, deduplicate added
   lines into one bounded prompt (`<= 2000` chars), re-probe the composed result.
4. **T2 approval**: `confirm=false` returns review + evidence only. Nothing is written until
   `confirm=true`, at which point the full before/after, adopted candidate IDs, score, and
   engine are appended to `revisions` (last 10) and recorded in `/api/audit`.

## Guardrails

- `PPC_UNSAFE_RE` refuses code/shell tokens (`eval`, `exec`, `os.system`, `subprocess`,
  `rm -rf`, `sudo`, `chmod 777`) and any instruction that weakens or bypasses approvals,
  consent, privacy, secrets, credentials, or guardrails.
- `sensitive_content()` blocks credential-shaped values at every stage.
- Base prompt retention is mandatory: a composed revision that drops any original line is
  rejected. Candidate and composed lengths are bounded.
- Never auto-distills lessons touching approvals, privacy, money, or security; reviewable
  prompt-template revision only, with rollback in `skills.json` `revisions`.

## Usage

```bash
# Review (T2 dry run, returns evidence + composed_prompt)
curl -sS -X POST http://127.0.0.1:8099/api/skills/evolve \
  -H 'Content-Type: application/json' \
  -d '{"name":"my-skill","instruction":"Cite one verified local fact before acting","k":2}'

# Apply only after review (T2 explicit confirm)
curl -sS -X POST http://127.0.0.1:8099/api/skills/evolve \
  -H 'Content-Type: application/json' \
  -d '{"name":"my-skill","instruction":"Cite one verified local fact before acting","k":2,"confirm":true}'
```

## Guarded collective distillation (`/api/skills/distill`)

Recurring proven memories (`uses >= min_uses`, default 2) are distilled into a **review-only**
prompt-template skill draft — no skill is created or applied automatically. Memories touching
approvals, consent, privacy, secrets, credentials, passwords, OTPs, payments, money, or
security are excluded before composition, alongside `PPC_UNSAFE_RE` and `sensitive_content`
checks. Evidence cites memory keys and use counts only; the draft must then be explicitly
saved via `/api/skills` and evolved via `/api/skills/evolve` with `confirm=true` (T2).

```bash
curl -sS -X POST http://127.0.0.1:8099/api/skills/distill \
  -H 'Content-Type: application/json' -d '{"min_uses":2}'
```

Verification: `python3 scripts/test_skills_ppc.py` (offline unit checks, no network).
