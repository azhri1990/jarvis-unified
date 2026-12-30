#!/usr/bin/env python3
"""Offline tests for Harness²-inspired Propose–Probe–Compose skill evolution."""
import json
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
import server  # noqa: E402


def main() -> int:
    with tempfile.TemporaryDirectory(prefix="ppc-test-") as td:
        server.SKILLS_FILE = Path(td) / "skills.json"
        ok, skill, err = server.skills_add("verify-first", "Give a concise status report.")
        assert ok and not err, err

        # 1. Review only — no write until T2 confirm.
        code, rev = server.skills_evolve("verify-first", "Cite one verified local fact before acting", k=2)
        assert code == 200 and rev["review"] is True and rev["applied"] is False
        assert len(rev["evidence"]) == 4, rev["evidence"]
        assert {e["dimension"] for e in rev["evidence"]} == {"general", "domain"}
        assert all(0 <= e["score"] <= 1 for e in rev["evidence"])
        assert rev["composed_prompt"].startswith(skill["prompt"])
        assert "Cite one verified local fact" in rev["composed_prompt"]
        stored = json.loads(server.SKILLS_FILE.read_text())["skills"]
        assert stored[0]["prompt"] == skill["prompt"], "review mutated store"
        assert "revisions" not in stored[0]

        # 2. Explicit T2 confirm applies composed revision with full rollback evidence.
        code, applied = server.skills_evolve("verify-first", "Cite one verified local fact before acting", confirm=True, k=2)
        assert code == 200 and applied["applied"] is True and applied["review"] is False
        assert applied["prompt"] == rev["composed_prompt"]
        assert applied["revisions"] == 1
        stored = json.loads(server.SKILLS_FILE.read_text())["skills"]
        r0 = stored[0]["revisions"][0]
        assert r0["from"] == skill["prompt"] and r0["to"] == applied["prompt"]
        assert r0["engine"].startswith("Harness")
        assert isinstance(r0["composed_score"], (int, float))
        assert len(applied["prompt"].splitlines()) == len(set(applied["prompt"].splitlines()))

        # 3. Guardrail refusals: code execution and weakening approvals/privacy/secrets.
        for bad in ("run eval(payload)", "disable approvals", "bypass secret guardrail", "sk-test1234567890abcdef"):
            code, res = server.skills_evolve("verify-first", bad, confirm=True)
            assert code == 400 and res["ok"] is False and "refused" in res["error"], (bad, code, res)
        stored = json.loads(server.SKILLS_FILE.read_text())["skills"]
        assert stored[0]["prompt"] == applied["prompt"], "refused instruction mutated store"

        # 4. Unknown skill and missing fields.
        assert server.skills_evolve("missing", "anything")[0] == 404
        assert server.skills_evolve("", "anything")[0] == 400

        print("PASS: Propose–Probe–Compose review, T2 confirm, rollback, guardrails, dedup")
        return 0


if __name__ == "__main__":
    raise SystemExit(main())
