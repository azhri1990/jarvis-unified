#!/usr/bin/env python3
"""V3Code-inspired clean-room core: local hybrid retrieval, cyber scan, gated drafts.

Stdlib only. No embeddings download, no telemetry, no code execution, no duplicate
agents or servers. Every path is confined to the canonical /workspace/iron-jarvis root.
"""

from __future__ import annotations

import difflib
import json
import math
import os
import re
import shutil
import threading
import time
from collections import defaultdict
from pathlib import Path

SKIP_DIRS = {
    ".git", "state", "logs", "runtime", "node_modules", "__pycache__", ".venv",
    "projects/jarvis-apk/build", "projects/jarvis-apk/dist",
    "projects/jarvis-apk/keystore", "projects/android-control-plane",
    "projects/freefall", "projects/open-skydive", "projects/joyride",
}
ALLOWED_EXT = {".py", ".js", ".css", ".html", ".md", ".json", ".java", ".sh", ".xml"}
TOKEN_RE = re.compile(r"[A-Za-z0-9_]{2,}")
SECRET_RE = re.compile(
    r"(?i)(sk-[A-Za-z0-9_-]{16,}|bearer\s+[A-Za-z0-9._-]{12,}|mcp_token|"
    r"eyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)"
)
UNSAFE_RULES = [
    ("python-eval", re.compile(r"(?<![\w.])eval\s*\(")),
    ("python-exec", re.compile(r"(?<![\w.])exec\s*\(")),
    ("shell-system", re.compile(r"os\.system\s*\(")),
    ("shell-popen", re.compile(r"subprocess\.(Popen|call|run|check_output)\s*\([^)]*shell\s*=\s*True")),
    ("java-runtime-exec", re.compile(r"Runtime\.getRuntime\(\)\.exec\s*\(")),
    ("destructive-rm", re.compile(r"\brm\s+-[rf]{1,2}\s+/")),
]
DRAFT_ALLOW = ("README.md", "CHANGELOG.md", "docs/", "agents/")

_LOCK = threading.Lock()
_CACHE: dict = {"at": 0.0, "docs": [], "terms": {}, "df": {}, "avg_len": 1.0}


def _allowed_rel(rel: str) -> bool:
    if rel.startswith("/") or ".." in Path(rel).parts:
        return False
    p = Path(rel)
    if p.name.startswith("."):
        return False
    if p.suffix.lower() not in ALLOWED_EXT:
        return False
    for skip in SKIP_DIRS:
        if rel == skip or rel.startswith(skip + "/"):
            return False
    return True


def _redact(line: str) -> str:
    return SECRET_RE.sub("[REDACTED]", line)


def _tokenize(text: str) -> list[str]:
    return [t.lower() for t in TOKEN_RE.findall(text)]


def _scan(root: Path, max_files: int = 1800, max_bytes: int = 180000) -> tuple[list[dict], dict]:
    docs: list[dict] = []
    terms: dict[str, list[tuple[int, int]]] = defaultdict(list)
    for dirpath, dirnames, filenames in os.walk(str(root)):
        rel_dir = os.path.relpath(dirpath, str(root)).replace(os.sep, "/")
        dirnames[:] = [d for d in dirnames
                       if not any((rel_dir + "/" + d if rel_dir != "." else d) == s
                                  or (rel_dir + "/" + d if rel_dir != "." else d) + "/" == s
                                  for s in SKIP_DIRS)
                       and not d.startswith(".")]
        for fn in sorted(filenames):
            rel = fn if rel_dir == "." else rel_dir + "/" + fn
            if not _allowed_rel(rel):
                continue
            fp = Path(dirpath) / fn
            try:
                if fp.is_symlink() or fp.stat().st_size > max_bytes:
                    continue
                text = fp.read_text(encoding="utf-8", errors="replace")
            except Exception:
                continue
            lines = text.splitlines()
            toks = _tokenize(text)
            if not toks:
                continue
            idx = len(docs)
            counts: dict[str, int] = defaultdict(int)
            for t in toks:
                counts[t] += 1
            for t, c in counts.items():
                terms[t].append((idx, c))
            docs.append({"path": rel, "lines": lines, "length": len(toks), "size": len(text)})
            if len(docs) >= max_files:
                return docs, dict(terms)
    return docs, dict(terms)


def build_index(root: Path, force: bool = False) -> dict:
    with _LOCK:
        now = time.time()
        if not force and _CACHE["docs"] and now - _CACHE["at"] < 300:
            return {"ok": True, "cached": True, "files": len(_CACHE["docs"]),
                    "terms": len(_CACHE["terms"]), "age_s": round(now - _CACHE["at"], 1)}
        docs, terms = _scan(root)
        n = max(1, len(docs))
        df = {t: len(postings) for t, postings in terms.items()}
        avg = sum(d["length"] for d in docs) / n
        _CACHE.update({"at": now, "docs": docs, "terms": terms, "df": df, "avg_len": max(1.0, avg)})
        return {"ok": True, "cached": False, "files": len(docs), "terms": len(terms)}


def search(root: Path, query: str, limit: int = 8) -> dict:
    build_index(root)
    q = (query or "").strip()
    if not q:
        return {"ok": True, "query": q, "hits": [], "files": len(_CACHE["docs"])}
    qtoks = list(dict.fromkeys(_tokenize(q)))
    if not qtoks:
        return {"ok": True, "query": q, "hits": [], "files": len(_CACHE["docs"])}
    n = max(1, len(_CACHE["docs"]))
    scores: dict[int, float] = defaultdict(float)
    for t in qtoks:
        postings = _CACHE["terms"].get(t)
        if not postings:
            continue
        idf = math.log(1.0 + (n - len(postings) + 0.5) / (len(postings) + 0.5))
        for doc_idx, tf in postings:
            d = _CACHE["docs"][doc_idx]
            norm = 1.0 + math.log(tf) * (1.0 / (1.0 + 0.25 * (d["length"] / _CACHE["avg_len"] - 1.0)))
            scores[doc_idx] += idf * norm
    low_q = q.lower()
    hits = []
    for doc_idx, score in sorted(scores.items(), key=lambda kv: kv[1], reverse=True)[:max(limit, 1)]:
        d = _CACHE["docs"][doc_idx]
        best_line = 1
        best_snippet = ""
        best_sc = -1.0
        for i, line in enumerate(d["lines"], 1):
            ll = line.lower()
            sc = 0.0
            if low_q in ll:
                sc += 6.0
            sc += sum(1 for t in qtoks if t in ll) * 0.4
            if d["path"].lower().endswith(ll.strip()):
                continue
            if sc > best_sc:
                best_sc = sc
                best_line = i
                best_snippet = line.strip()[:220]
        if low_q in d["path"].lower():
            score *= 1.25
        hits.append({
            "path": d["path"], "line": best_line,
            "snippet": _redact(best_snippet), "score": round(score, 3),
        })
    return {"ok": True, "query": q, "files": n, "hits": hits[:max(limit, 1)]}


def cyber_scan(root: Path) -> dict:
    build_index(root)
    findings = []
    scanned = 0
    for d in _CACHE["docs"]:
        p = d["path"]
        if not p.endswith((".py", ".js", ".java", ".sh")):
            continue
        scanned += 1
        for lineno, line in enumerate(d["lines"], 1):
            stripped = line.strip()
            if not stripped or stripped.startswith(("#", "//", "/*", "*")):
                continue
            if "SENSITIVE_RE" in line or "UNSAFE_RULES" in line or "guardrail" in line.lower():
                continue
            for rule, pat in UNSAFE_RULES:
                if pat.search(line):
                    findings.append({"path": p, "line": lineno, "rule": rule,
                                     "snippet": _redact(stripped[:160])})
            if (".innerHTML" in line and "${" in line and "esc(" not in line
                    and "fmt" not in line):
                findings.append({"path": p, "line": lineno, "rule": "js-raw-innerhtml",
                                 "snippet": _redact(stripped[:160])})
    return {"ok": True, "clean": not findings, "scanned_files": scanned,
            "findings": findings[:40], "mode": "static local audit · no execution"}


def draft_preview(root: Path, rel: str, instruction: str, confirm: bool = False,
                  backup_dir: Path | None = None, on_applied=None) -> tuple[int, dict]:
    p = (rel or "").strip().lstrip("/")
    ins = (instruction or "").strip()[:400]
    if not p or not any(p == a or p.startswith(a) for a in DRAFT_ALLOW) or not p.endswith(".md"):
        return 400, {"ok": False, "error": "draft allowed only for README.md, CHANGELOG.md, docs/*.md, agents/*.md"}
    if not _allowed_rel(p):
        return 400, {"ok": False, "error": "invalid path"}
    target = root / p
    if not target.is_file():
        return 404, {"ok": False, "error": "document not found"}
    if not ins:
        return 400, {"ok": False, "error": "instruction is required"}
    if SECRET_RE.search(ins) or re.search(r"(?i)\b(eval|exec|os\.system|subprocess|rm -rf|sudo)\b", ins):
        return 400, {"ok": False, "error": "refused: unsafe or sensitive instruction"}
    try:
        original = target.read_text(encoding="utf-8")
        stamp = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        addition = f"\n\n## MCU Draft Note — {stamp}\n\n{ins}\n"
        updated = original.rstrip() + addition
        diff = "".join(difflib.unified_diff(
            original.splitlines(keepends=True), updated.splitlines(keepends=True),
            fromfile=p, tofile=p, n=2,
        ))
        if not confirm:
            return 200, {"ok": True, "review": True, "path": p, "applied": False,
                         "diff": diff[:6000], "hint": "call again with confirm=true to apply"}
        backup_file = None
        if backup_dir is not None:
            backup_dir.mkdir(parents=True, exist_ok=True)
            backup_file = backup_dir / Path(p).name
            shutil.copy2(target, backup_file)
        target.write_text(updated, encoding="utf-8")
        build_index(root, force=True)
        if on_applied is not None:
            on_applied(p, str(backup_file) if backup_file else "")
        return 200, {"ok": True, "review": False, "path": p, "applied": True, "bytes": len(updated)}
    except Exception as e:
        return 500, {"ok": False, "error": f"{type(e).__name__}: {str(e)[:160]}"}
