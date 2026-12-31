#!/usr/bin/env python3
"""Iron JARVIS unified local server (stdlib only).

Serves the Iron Man HUD + Thinking Orbs UI and the APK-compatible API surface
on 127.0.0.1:8099 by default. Proxies chat through the single canonical model
gateway (OmniRoute) and reports health of the unified stack services.
"""

from __future__ import annotations

import argparse
import base64
import concurrent.futures
import glob
import json
import os
import platform
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import mcu_core

ROOT = Path(__file__).resolve().parent
CONFIG_PATH = ROOT / "config" / "stack.json"
CONFIG = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
STATE_DIR = ROOT / "state"
LOG_DIR = ROOT / "logs"
STATE_DIR.mkdir(parents=True, exist_ok=True)
LOG_DIR.mkdir(parents=True, exist_ok=True)

SERVER_NAME = CONFIG.get("name", "iron-jarvis")
SERVER_VERSION = CONFIG.get("version", "1.0.0")
START_TIME = time.time()

STATE_LOCK = threading.Lock()
STT_LOCK = threading.Lock()
STATE = {
    "state": "idle",
    "detail": "HUD online, awaiting input",
    "updated": time.time(),
    "history": [],
}
WAKE = {
    "enabled": True,
    "listening": False,
    "wake_word": "jarvis",
    "chunks": 0,
    "bytes": 0,
    "last_feed_at": 0.0,
    "last_wake_at": 0.0,
    "last_feed_code": None,
}
CHAT_HISTORY: list[dict] = []
CHAT_LOCK = threading.Lock()
MEMORY_FILE = STATE_DIR / "memory.json"
SKILLS_FILE = STATE_DIR / "skills.json"
STORE_LOCK = threading.Lock()
_WEATHER_CACHE_LOCK = threading.Lock()
SENSITIVE_RE = re.compile(
    r"(?i)(sk-[A-Za-z0-9_-]{16,}|bearer\s+[A-Za-z0-9._-]{12,}|mcp_token|"
    r"eyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}|"
    r"-----BEGIN [A-Z ]*PRIVATE KEY-----|api[_-]?key\s*[:=]\s*\S{12,})"
)

_PROBE_CACHE: dict = {"at": 0.0, "data": None}
_PROBE_LOCK = threading.Lock()
_SELFHEAL_LAST: dict = {}

ORB_MAP = CONFIG.get("orb_map", {})
ORB_VARIANTS = CONFIG.get("orb_variants", {})
VALID_STATES = set(ORB_MAP.keys())


def now_iso() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def _load_orb_state() -> None:
    p = STATE_DIR / "orb-state.json"
    try:
        d = json.loads(p.read_text(encoding="utf-8"))
        if isinstance(d, dict) and d.get("state") in VALID_STATES:
            with STATE_LOCK:
                STATE["state"] = d["state"]
                STATE["detail"] = str(d.get("detail", STATE["detail"]))
                STATE["updated"] = float(d.get("updated", STATE["updated"]))
    except Exception:
        pass


def _save_orb_state() -> None:
    p = STATE_DIR / "orb-state.json"
    try:
        with STATE_LOCK:
            data = {
                "state": STATE["state"],
                "detail": STATE["detail"],
                "updated": STATE["updated"],
            }
        tmp = p.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, indent=2), encoding="utf-8")
        tmp.replace(p)
    except Exception:
        pass


def orb_payload() -> dict:
    with STATE_LOCK:
        state = STATE["state"]
        detail = STATE["detail"]
        updated = STATE["updated"]
        history = list(STATE["history"][-20:])
    orb_state = ORB_MAP.get(state, "idle")
    variant = ORB_VARIANTS.get(orb_state) or ORB_VARIANTS.get(state) or "default"
    return {
        "state": state,
        "orb_state": orb_state,
        "variant": variant,
        "detail": detail,
        "updated": updated,
        "updated_iso": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(updated)),
        "history": history,
    }


def set_orb_state(state: str, detail: str, source: str = "api") -> bool:
    if state not in VALID_STATES:
        return False
    t = time.time()
    with STATE_LOCK:
        STATE["history"].append({"state": state, "detail": detail, "at": t, "source": source})
        STATE["history"] = STATE["history"][-50:]
        STATE["state"] = state
        STATE["detail"] = detail
        STATE["updated"] = t
    _save_orb_state()
    return True


def parse_url(url: str):
    u = urllib.parse.urlparse(url)
    host = u.hostname or "127.0.0.1"
    port = u.port or (443 if u.scheme == "https" else 80)
    return host, port


def tcp_probe(url: str, timeout: float = 0.35) -> bool:
    try:
        host, port = parse_url(url)
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except Exception:
        return False


def http_probe(url: str, timeout: float = 2.0):
    """Return (responsive, status_code, error, latency_ms). Any HTTP status counts as responsive."""
    t0 = time.time()
    req = urllib.request.Request(url, method="GET", headers={"User-Agent": f"{SERVER_NAME}/{SERVER_VERSION}"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            code = getattr(r, "status", 200)
            r.read(256)
            return True, code, None, round((time.time() - t0) * 1000, 1)
    except urllib.error.HTTPError as e:
        try:
            e.read(256)
        except Exception:
            pass
        return True, e.code, None, round((time.time() - t0) * 1000, 1)
    except Exception as e:
        return False, None, type(e).__name__ + ": " + str(e)[:120], round((time.time() - t0) * 1000, 1)


def discover_service_url(svc: dict) -> str | None:
    """Find an already-running canonical serve process (no duplicate owners).

    Used when a service binds a dynamic loopback port (e.g. iCode-managed
    larpcode/opencode with `--port 0` or an ephemeral port). Never spawns a
    process; only reads `/proc/<pid>/cmdline`.
    """
    needles = svc.get("process_match") or []
    if not needles:
        return None
    candidates = []
    for entry in glob.glob("/proc/[0-9]*/cmdline"):
        try:
            args = [a for a in Path(entry).read_bytes().decode("utf-8", "replace").split("\x00") if a]
        except Exception:
            continue
        if not args:
            continue
        joined = " ".join(args)
        if not all(n in joined for n in needles):
            continue
        host = "127.0.0.1"
        port = None
        for i, a in enumerate(args):
            if a == "--hostname" and i + 1 < len(args) and args[i + 1] in ("127.0.0.1", "localhost"):
                host = "127.0.0.1"
            elif a == "--port" and i + 1 < len(args) and args[i + 1].isdigit():
                port = int(args[i + 1])
            elif a.startswith("--port=") and a.split("=", 1)[1].isdigit():
                port = int(a.split("=", 1)[1])
        if port and 0 < port < 65536 and port not in (20128,):
            if tcp_probe(f"http://{host}:{port}", timeout=0.3):
                candidates.append(f"http://{host}:{port}")
    return sorted(candidates)[0] if candidates else None


def probe_one(name: str, svc: dict) -> dict:
    url = svc.get("url", "")
    listening = tcp_probe(url)
    if not listening and svc.get("process_match"):
        discovered = discover_service_url(svc)
        if discovered:
            url = discovered
            listening = True
    result = {
        "name": name,
        "url": url,
        "role": svc.get("role", ""),
        "listening": listening,
        "responsive": False,
        "status_code": None,
        "latency_ms": None,
        "error": None,
        "state": "down",
    }
    if not listening:
        result["error"] = "no listener"
        return result
    health_path = svc.get("health_path")
    if not health_path:
        result["responsive"] = True
        result["state"] = "ok"
        return result
    ok, code, err, ms = http_probe(url.rstrip("/") + health_path)
    result["responsive"] = ok
    result["status_code"] = code
    result["latency_ms"] = ms
    result["error"] = err
    if not ok:
        result["state"] = "unresponsive"
    elif code is not None and 200 <= code < 400:
        result["state"] = "ok"
    elif code in (401, 403):
        result["state"] = "auth-required"
    else:
        result["state"] = "degraded"
    return result


def probe_services(force: bool = False, max_age: float = 4.0) -> dict:
    with _PROBE_LOCK:
        cached = _PROBE_CACHE["data"]
        age = time.time() - _PROBE_CACHE["at"]
        if cached is not None and not force and age < max_age:
            return json.loads(json.dumps(cached))
    services = CONFIG.get("services", {})
    results = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, len(services))) as ex:
        futs = {ex.submit(probe_one, name, svc): name for name, svc in services.items()}
        for fut in concurrent.futures.as_completed(futs):
            name = futs[fut]
            try:
                results[name] = fut.result()
            except Exception as e:
                results[name] = {"name": name, "state": "error", "error": str(e)[:120]}
    ordered = {name: results.get(name, {"name": name, "state": "error"}) for name in services}
    with _PROBE_LOCK:
        _PROBE_CACHE["at"] = time.time()
        _PROBE_CACHE["data"] = ordered
    return json.loads(json.dumps(ordered))


def health_payload(force: bool = False) -> dict:
    services = probe_services(force=force)
    issues = []
    for name, s in services.items():
        if s.get("state") not in ("ok", "auth-required"):
            issues.append({
                "service": name,
                "state": s.get("state"),
                "detail": s.get("error") or f"HTTP {s.get('status_code')}",
                "url": s.get("url"),
            })
    return {
        "ok": True,
        "degraded": bool(issues),
        "name": SERVER_NAME,
        "version": SERVER_VERSION,
        "time": now_iso(),
        "uptime_s": round(time.time() - START_TIME, 1),
        "orb": orb_payload(),
        "voice": voice_payload(),
        "voice_identity": CONFIG.get("voice", {}),
        "skydive": {
            "installed": (ROOT / "scripts" / "skydive_android.py").is_file(),
            "cli": "iron-jarvis skydive",
            "mode": "dry-run (--execute required)",
        },
        "recovery": (
            "Host-side OmniRoute recovery: omniroute restart (or omniroute serve --daemon), then omniroute health"
            if issues else None
        ),
        "services": services,
        "gateway_quota": gateway_quota_payload(),
        "issues": issues,
        "endpoints": {
            "hud": "/",
            "health": "/api/health",
            "chat": "/api/chat",
            "state": "/api/state",
            "wake_watch": "/api/voice/wake-watch",
            "feed_audio": "/api/voice/wake-watch/feed-audio",
            "transcribe": "/api/voice/transcribe",
            "stt": "/api/stt",
            "selfheal": "/api/selfheal/status",
            "memory": "/api/memory",
            "skills": "/api/skills",
            "skills_evolve": "/api/skills/evolve",
            "skills_distill": "/api/skills/distill",
            "policy": "/api/policy",
            "briefing": "/api/briefing",
            "index": "/api/index",
            "context": "/api/context",
            "cyber": "/api/cyber/scan",
            "stack_map": "/api/stack/map",
            "chat_stream": "/api/chat/stream",
            "stop": "/api/stop",
            "audit": "/api/audit",
            "undo": "/api/undo",
            "approvals": "/api/approvals",
        },
    }


_HEX_VERSION_CACHE: dict = {"path": None, "version": None}
_HEX_VERSION_LOCK = threading.Lock()


def _hex_version(binary: str) -> str | None:
    with _HEX_VERSION_LOCK:
        if _HEX_VERSION_CACHE["path"] == binary and _HEX_VERSION_CACHE["version"]:
            return _HEX_VERSION_CACHE["version"]
    try:
        proc = subprocess.run([binary, "--version"], capture_output=True, text=True, timeout=5)
        out = (proc.stdout or proc.stderr or "").strip()
        if proc.returncode == 0 and out:
            ver = out.split()[-1]
            with _HEX_VERSION_LOCK:
                _HEX_VERSION_CACHE["path"] = binary
                _HEX_VERSION_CACHE["version"] = ver
            return ver
    except Exception:
        pass
    return None


def stt_payload() -> dict:
    stt = CONFIG.get("stt", {})
    binary = stt.get("binary", "/usr/local/bin/hex")
    support_dir = Path(stt.get("support_dir", str(ROOT / "runtime" / "hex")))
    model_file = Path(stt.get("model_file", str(support_dir / "models" / "parakeet-unified-en-0.6b-Q8_0.gguf")))
    binary_ok = Path(binary).is_file() and os.access(binary, os.X_OK)
    model_ok = model_file.is_file()
    version = _hex_version(binary) if binary_ok else None
    if binary_ok and model_ok:
        state = "ok"
    elif binary_ok:
        state = "model-missing"
    elif model_ok:
        state = "binary-missing"
    else:
        state = "unavailable"
    return {
        "provider": stt.get("provider", "hex"),
        "engine": "local",
        "state": state,
        "ready": state == "ok",
        "binary": binary,
        "version": version,
        "model": stt.get("model", "Parakeet Unified English"),
        "model_file": str(model_file),
        "default_language": stt.get("default_language", "en"),
        "formats": stt.get("formats", []),
        "max_audio_bytes": int(stt.get("max_audio_bytes", 10 * 1024 * 1024)),
        "timeout_seconds": float(stt.get("timeout_seconds", 120)),
        "audio_retained": False,
        "note": "Audio is transcribed locally by Hex; temp file is deleted immediately and never logged.",
    }


def transcribe_audio(raw: bytes, filename: str = "", language: str = "") -> tuple[bool, dict]:
    """Run local Hex STT on raw audio bytes. Temp file is always removed."""
    stt = CONFIG.get("stt", {})
    binary = stt.get("binary", "/usr/local/bin/hex")
    support_dir = str(stt.get("support_dir", str(ROOT / "runtime" / "hex")))
    limit = int(stt.get("max_audio_bytes", 10 * 1024 * 1024))
    if not raw:
        return False, {"ok": False, "error": "audio body is empty", "code": "empty-audio"}
    if len(raw) > limit:
        return False, {"ok": False, "error": f"audio exceeds {limit} bytes", "code": "too-large"}
    if not (Path(binary).is_file() and os.access(binary, os.X_OK)):
        return False, {"ok": False, "error": f"Hex CLI not found at {binary}", "code": "stt-unavailable"}
    model_file = Path(stt.get("model_file", str(Path(support_dir) / "models" / "parakeet-unified-en-0.6b-Q8_0.gguf")))
    if not model_file.is_file():
        return False, {"ok": False, "error": "Hex model is not installed", "code": "model-missing"}

    allowed = set(stt.get("formats", ["wav", "mp3", "m4a", "mp4", "mov", "flac", "ogg", "oga", "webm", "aac", "aiff", "caf"]))
    ext = Path(filename or "").suffix.lower().lstrip(".")
    if ext not in allowed:
        ext = "wav"
    lang = (language or "").strip()[:16]
    tmpdir = STATE_DIR / "tmp"
    tmpdir.mkdir(parents=True, exist_ok=True)
    fd, tmp_path = tempfile.mkstemp(prefix="jarvis-stt-", suffix="." + ext, dir=str(tmpdir))
    try:
        with os.fdopen(fd, "wb") as fh:
            fh.write(raw)
        cmd = [binary, "transcribe", tmp_path, "--json"]
        if lang:
            cmd += ["--language", lang]
        env = dict(os.environ)
        env["HEX_APPLICATION_SUPPORT_DIR"] = support_dir
        env["XDG_CONFIG_HOME"] = str(Path(support_dir) / "config")
        timeout = float(stt.get("timeout_seconds", 120))
        t0 = time.time()
        try:
            with STT_LOCK:
                proc = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, env=env)
        except subprocess.TimeoutExpired:
            return False, {"ok": False, "error": f"Hex transcription timed out after {timeout:.0f}s", "code": "timeout", "provider": "hex"}
        ms = round((time.time() - t0) * 1000, 1)
        stdout = (proc.stdout or "").strip()
        parsed = None
        if stdout:
            try:
                parsed = json.loads(stdout)
            except Exception:
                # Hex may print a log line before the JSON reply.
                for line in reversed(stdout.splitlines()):
                    line = line.strip()
                    if line.startswith("{"):
                        try:
                            parsed = json.loads(line)
                            break
                        except Exception:
                            continue
        if isinstance(parsed, dict):
            status = parsed.get("status")
            if status == "transcript":
                text = str(parsed.get("text") or "")
                return True, {
                    "ok": True,
                    "provider": "hex",
                    "text": text,
                    "no_speech": not bool(text.strip()),
                    "language": lang or stt.get("default_language", "en"),
                    "model": stt.get("model"),
                    "latency_ms": ms,
                    "audio_retained": False,
                }
            if status == "error":
                code = str(parsed.get("code") or "stt-error")
                if code == "no-speech":
                    return True, {
                        "ok": True,
                        "provider": "hex",
                        "text": "",
                        "no_speech": True,
                        "code": "no-speech",
                        "language": lang or stt.get("default_language", "en"),
                        "model": stt.get("model"),
                        "latency_ms": ms,
                        "audio_retained": False,
                    }
                return False, {
                    "ok": False,
                    "provider": "hex",
                    "error": str(parsed.get("message") or code)[:300],
                    "code": code,
                    "latency_ms": ms,
                }
        if proc.returncode == 4:
            return True, {
                "ok": True, "provider": "hex", "text": "", "no_speech": True, "code": "no-speech",
                "language": lang or stt.get("default_language", "en"), "model": stt.get("model"),
                "latency_ms": ms, "audio_retained": False,
            }
        if proc.returncode == 0 and stdout and not stdout.startswith("{"):
            return True, {
                "ok": True, "provider": "hex", "text": stdout, "no_speech": False,
                "language": lang or stt.get("default_language", "en"), "model": stt.get("model"),
                "latency_ms": ms, "audio_retained": False,
            }
        err = (proc.stderr or "").strip()[:300] or f"Hex exited with code {proc.returncode}"
        return False, {"ok": False, "provider": "hex", "error": err, "code": "stt-failed", "latency_ms": ms}
    finally:
        try:
            os.unlink(tmp_path)
        except Exception:
            pass


def decode_audio_b64(value) -> bytes:
    s = str(value or "").strip()
    if s.lower().startswith("data:") and "," in s:
        s = s.split(",", 1)[1]
    if not s:
        return b""
    pad = "=" * (-len(s) % 4)
    return base64.b64decode(s + pad, validate=False)


def voice_payload() -> dict:
    with STATE_LOCK:
        w = dict(WAKE)
    recent = bool(w["last_feed_at"] and (time.time() - w["last_feed_at"] < 30))
    return {
        "enabled": w["enabled"],
        "listening": recent and w["enabled"],
        "wake_word": w["wake_word"],
        "chunks": w["chunks"],
        "bytes": w["bytes"],
        "last_feed_at": w["last_feed_at"] or None,
        "last_feed_iso": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(w["last_feed_at"])) if w["last_feed_at"] else None,
        "last_wake_at": w["last_wake_at"] or None,
        "last_feed_code": w["last_feed_code"],
        "audio_retained": False,
        "stt": stt_payload(),
    }


def load_agent_text(agent: str) -> str:
    # Unified core: jarvis.md is canonical; tactical.md is a symlink alias to it.
    if str(agent).lower() in ("tactical", "unified"):
        agent = "jarvis"
    meta = CONFIG.get("agents", {}).get(agent)
    if not meta:
        return ""
    try:
        raw = Path(meta["file"]).read_text(encoding="utf-8")
    except Exception:
        return ""
    if raw.startswith("---"):
        parts = raw.split("---", 2)
        if len(parts) >= 3:
            return parts[2].strip()
    return raw.strip()


def register_hint(agent: str, mode: str) -> str:
    """Unified core register selector: JARVIS (composed) vs TACTICAL CORE (tactical)."""
    tactical = "[TACTICAL REGISTER · cold, terse, evidence-first; finding + proof + exact fix; no banter]"
    hints = []
    if str(agent).lower() == "tactical":
        hints.append(tactical)
    if str(mode).lower() == "tactical":
        hints.append(tactical)
    return ("\n".join(dict.fromkeys(hints)) + "\n") if hints else ""


def gateway_key() -> str:
    env_name = CONFIG.get("gateway", {}).get("key_env", "OMNIROUTE_API_KEY")
    v = os.environ.get(env_name, "").strip()
    if v:
        return v
    cands = [CONFIG.get("gateway", {}).get("key_file", ""), str(ROOT / "config" / "omniroute.key")]
    for c in cands:
        if c and Path(c).is_file():
            try:
                t = Path(c).read_text(encoding="utf-8").strip()
                if t:
                    return t
            except Exception:
                pass
    return ""


DEFAULT_FALLBACK_MODEL = "aihorde/koboldcpp/Llama-3.2-3B-Instruct"

_GW_QUOTA_LOCK = threading.Lock()
_GW_CALLS: list[float] = []
_GW_FALLBACKS: list[float] = []


def _record_gateway_attempt(model: str, is_fallback: bool) -> None:
    now = time.time()
    cutoff = now - 3600
    with _GW_QUOTA_LOCK:
        _GW_CALLS[:] = [t for t in _GW_CALLS if t >= cutoff]
        _GW_FALLBACKS[:] = [t for t in _GW_FALLBACKS if t >= cutoff]
        if model.startswith("kg/"):
            _GW_CALLS.append(now)
        if is_fallback:
            _GW_FALLBACKS.append(now)


def gateway_quota_payload() -> dict:
    now = time.time()
    cutoff = now - 3600
    with _GW_QUOTA_LOCK:
        _GW_CALLS[:] = [t for t in _GW_CALLS if t >= cutoff]
        _GW_FALLBACKS[:] = [t for t in _GW_FALLBACKS if t >= cutoff]
        used = len(_GW_CALLS)
        fb = len(_GW_FALLBACKS)
    limit = 200
    return {
        "provider": "kilo-gateway",
        "model": CONFIG.get("gateway", {}).get("default_model"),
        "used_last_hour": used,
        "hourly_limit": limit,
        "remaining_estimate": max(0, limit - used),
        "fallback_attempts_last_hour": fb,
    }


def call_gateway(message: str, agent: str, timeout: float | None = None,
                 model: str | None = None, allow_fallback: bool = True,
                 deadline: float | None = None):
    gw = CONFIG.get("gateway", {})
    url = gw.get("base_url", "http://127.0.0.1:20128/v1").rstrip("/") + gw.get("chat_path", "/chat/completions")
    model = model or gw.get("default_model", "auto/best-coding")
    fallback = gw.get("fallback_model", DEFAULT_FALLBACK_MODEL)
    now = time.time()
    if deadline is None:
        deadline = now + float(gw.get("total_timeout_seconds", 26))
    if timeout is None:
        timeout = float(gw.get("timeout_seconds", 12))
    timeout = max(1.0, min(timeout, deadline - now))
    system = load_agent_text(agent) or f"You are {agent}, part of the Iron JARVIS stack."
    payload = {
        "model": model,
        "stream": False,
        "messages": [
            {"role": "system", "content": system},
            {"role": "user", "content": message},
        ],
    }
    data = json.dumps(payload).encode("utf-8")
    headers = {"Content-Type": "application/json", "User-Agent": f"{SERVER_NAME}/{SERVER_VERSION}"}
    key = gateway_key()
    if key:
        headers["Authorization"] = "Bearer " + key
    req = urllib.request.Request(url, data=data, headers=headers, method="POST")
    t0 = time.time()
    _record_gateway_attempt(model, is_fallback=not allow_fallback)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw = r.read(2_000_000)
            code = getattr(r, "status", 200)
        obj = json.loads(raw.decode("utf-8", "replace"))
        reply = ""
        try:
            reply = obj["choices"][0]["message"].get("content") or ""
        except Exception:
            reply = obj.get("reply") or obj.get("content") or ""
        if not str(reply).strip():
            # Reasoning-only or empty completion: treat as failed so fallback can serve.
            raise ValueError("gateway returned empty completion")
        return True, reply, None, {"status_code": code, "model": obj.get("model", model), "latency_ms": round((time.time() - t0) * 1000, 1)}
    except Exception as e:
        if allow_fallback and fallback and fallback != model and time.time() < deadline:
            return call_gateway(message, agent, timeout, model=fallback, allow_fallback=False, deadline=deadline)
        if isinstance(e, urllib.error.HTTPError):
            body = ""
            try:
                body = e.read(600).decode("utf-8", "replace")
            except Exception:
                pass
            return False, "", f"gateway HTTP {e.code}: {body[:240]}", {"status_code": e.code, "latency_ms": round((time.time() - t0) * 1000, 1)}
        return False, "", f"gateway unreachable: {type(e).__name__}: {str(e)[:160]}", {"latency_ms": round((time.time() - t0) * 1000, 1)}


ACTIVE_RUNS: dict[str, threading.Event] = {}
RUN_LOCK = threading.Lock()


def call_gateway_stream(message: str, agent: str, cancel: threading.Event,
                        on_delta, timeout: float | None = None,
                        model: str | None = None, allow_fallback: bool = True,
                        deadline: float | None = None) -> tuple[bool, str, str]:
    """Stream gateway tokens if available; otherwise stream honest offline fallback."""
    gw = CONFIG.get("gateway", {})
    url = gw.get("base_url", "http://127.0.0.1:20128/v1").rstrip("/") + gw.get("chat_path", "/chat/completions")
    model = model or gw.get("default_model", "auto/best-coding")
    fallback_model = gw.get("fallback_model", DEFAULT_FALLBACK_MODEL)
    now = time.time()
    if deadline is None:
        deadline = now + float(gw.get("total_timeout_seconds", 26))
    if timeout is None:
        timeout = float(gw.get("timeout_seconds", 12))
    timeout = max(1.0, min(timeout, deadline - now))
    system = load_agent_text(agent) or f"You are {agent}, part of the Iron JARVIS stack."
    payload = {"model": model, "stream": True,
               "messages": [{"role": "system", "content": system}, {"role": "user", "content": message}]}
    headers = {"Content-Type": "application/json", "User-Agent": f"{SERVER_NAME}/{SERVER_VERSION}"}
    key = gateway_key()
    if key:
        headers["Authorization"] = "Bearer " + key
    req = urllib.request.Request(url, data=json.dumps(payload).encode("utf-8"), headers=headers, method="POST")
    full = []
    _record_gateway_attempt(model, is_fallback=not allow_fallback)
    try:
        ctype = ""
        with urllib.request.urlopen(req, timeout=timeout) as r:
            ctype = (r.headers.get("Content-Type") or "").lower()
            raw_body = b""
            if "text/event-stream" not in ctype:
                raw_body = r.read(2_000_000)
            lines = (raw_body.decode("utf-8", "replace").splitlines() if raw_body else r)
            for raw_line in lines:
                if cancel.is_set():
                    return False, "".join(full), "stopped"
                line = raw_line.decode("utf-8", "replace").strip() if isinstance(raw_line, bytes) else raw_line.strip()
                if not line:
                    continue
                if "text/event-stream" not in ctype:
                    try:
                        obj = json.loads(line)
                        delta = obj.get("choices", [{}])[0].get("message", {}).get("content", "")
                        if delta:
                            full.append(delta)
                            on_delta(delta)
                        return True, "".join(full), None
                    except Exception:
                        continue
                if not line.startswith("data:"):
                    continue
                data = line[5:].strip()
                if data == "[DONE]":
                    break
                try:
                    obj = json.loads(data)
                    delta = obj.get("choices", [{}])[0].get("delta", {}).get("content", "")
                except Exception:
                    continue
                if delta:
                    full.append(delta)
                    on_delta(delta)
        if not "".join(full).strip():
            raise ValueError("gateway returned empty stream")
        return True, "".join(full), None
    except Exception as e:
        # Only retry on another provider if no partial tokens have been sent to the client yet.
        if (allow_fallback and fallback_model and fallback_model != model and not full
                and not cancel.is_set() and time.time() < deadline):
            return call_gateway_stream(message, agent, cancel, on_delta, timeout,
                                       model=fallback_model, allow_fallback=False, deadline=deadline)
        err = f"gateway unreachable: {type(e).__name__}: {str(e)[:120]}"
        fallback = offline_reply(agent, message, err)
        # Stream fallback sentence-by-sentence for consistent UX.
        chunks = re.split(r"(?<=[.!?\n])\s+", fallback)
        for ch in chunks:
            if cancel.is_set():
                return False, "".join(full), "stopped"
            full.append(ch + " ")
            on_delta(ch + " ")
            time.sleep(0.015)
        return False, "".join(full).strip(), err


_HN_CACHE: dict = {"at": 0.0, "titles": []}


def _hn_item_title(item_id) -> str:
    try:
        with urllib.request.urlopen(
                f"https://hacker-news.firebaseio.com/v0/item/{item_id}.json", timeout=2.0) as r:
            obj = json.loads(r.read(200_000).decode("utf-8", "replace"))
        if not isinstance(obj, dict):
            return ""
        return str(obj.get("title") or "")[:110].strip()
    except Exception:
        return ""


def hn_brief() -> str:
    """Keyless Hacker News top-story headlines (Awesome_APIs-inspired), 10-min cached.

    Fetches the three item records concurrently so worst-case latency is bounded by
    one item timeout (~4.5 s total), and serves stale headlines on upstream failure.
    """
    if _HN_CACHE["titles"] and time.time() - _HN_CACHE["at"] < 600:
        return "Top Hacker News: " + " · ".join(_HN_CACHE["titles"][:3])
    try:
        with urllib.request.urlopen("https://hacker-news.firebaseio.com/v0/topstories.json", timeout=2.5) as r:
            ids = json.loads(r.read(200_000).decode("utf-8", "replace"))[:3]
        if not isinstance(ids, list) or not ids:
            raise ValueError("empty topstories")
        with concurrent.futures.ThreadPoolExecutor(max_workers=min(3, len(ids))) as pool:
            titles = list(pool.map(_hn_item_title, ids))
        titles = [t for t in titles if t]
        if titles:
            _HN_CACHE.update({"at": time.time(), "titles": titles})
            return "Top Hacker News: " + " · ".join(titles[:3])
    except Exception:
        pass
    if _HN_CACHE["titles"]:
        return "Top Hacker News (cached): " + " · ".join(_HN_CACHE["titles"][:3])
    return "Hacker News feed unavailable at the moment, sir."


MODE_HINTS = {
    "plan": "Respond with a concise numbered plan and the single first action.",
    "debug": "State a hypothesis, the evidence needed, the smallest fix, and how to verify it.",
    "review": "Audit for correctness, safety, and regressions; cite exact files or lines when known.",
    "analyze": "Give a short structured analysis with facts, risks, and recommended next step.",
    "tactical": "Evidence-first security posture: finding, proof, exact fix; no banter.",
}


def fast_path_reply(message: str) -> str | None:
    """Deterministic local intents shared by /api/chat and /api/chat/stream (single owner)."""
    low_raw = (message or "").strip().lower()
    if low_raw in ("status", "health", "systems", "system status", "check status"):
        hp = health_payload()
        out = ("Systems nominal, sir." if not hp.get("degraded") else "I see degraded paths, sir.")
        out += f" HUD v{hp.get('version')} · uptime {round(hp.get('uptime_s', 0))}s\n"
        return out + "\n".join(f"- {k}: {v.get('state')}" for k, v in hp.get("services", {}).items())
    if low_raw in ("weather", "temperature", "forecast", "weather report"):
        w = weather_payload()
        return (f"{w.get('temperature_c')}°C, {w.get('condition')} in {w.get('location')}. "
                f"Feels like {w.get('feels_like_c')}°C, humidity {w.get('humidity_pct')}%, "
                f"AQI {w.get('us_aqi', '?')} ({w.get('aqi_label', '?')}) "
                f"(Open-Meteo)." if w.get("ok") else "Weather feed unavailable at the moment, sir.")
    if low_raw in ("aqi", "air quality", "haze", "pm2.5"):
        w = weather_payload()
        return (f"Air quality in {w.get('location')}: US AQI {w.get('us_aqi', '?')} "
                f"({w.get('aqi_label', '?')}), PM2.5 {w.get('pm2_5', '?')} µg/m³, "
                f"PM10 {w.get('pm10', '?')} µg/m³." if w.get("ok") else "Air quality feed unavailable, sir.")
    if low_raw in ("play music", "music", "spotify"):
        return "Opening your music app, sir. (Spotify handoff via device deep link — no credentials stored.)"
    if low_raw in ("time", "what time is it", "current time"):
        return f"Local time is {time.strftime('%H:%M:%S')}, sir."
    if low_raw in ("tech news", "hacker news", "hn", "news briefing"):
        return hn_brief()
    if low_raw in ("brief", "briefing", "good morning", "good afternoon", "good evening"):
        hour = time.localtime().tm_hour
        salute = "Good morning, sir." if hour < 12 else ("Good afternoon, sir." if hour < 18 else "Good evening, sir.")
        svc = probe_services()
        issues = [k for k, s in svc.items() if s.get("state") not in ("ok", "auth-required")]
        return salute + (" All canonical paths operational." if not issues
                         else f" Attention: {', '.join(issues)} unresponsive.")
    return None


def offline_reply(agent: str, message: str, err: str) -> str:
    svc = probe_services(force=True)
    rows = []
    for name, s in svc.items():
        rows.append(f"- {name}: {s.get('state')}")
    who = "J.A.R.V.I.S. UNIFIED CORE"
    tactical = str(agent).lower() == "tactical"
    quip = ("Gateway unresponsive. Evidence below; no action taken."
            if tactical else "I'm afraid the model gateway is indisposed at the moment, sir.")
    return (
        f"{quip}\n{who} unified core online; model gateway did not answer ({err}).\n"
        "Your message was received and not lost:\n"
        f"> {message[:400]}\n\n"
        "Stack status:\n" + "\n".join(rows) + "\n\n"
        "Fix: bring OmniRoute up on http://127.0.0.1:20128 (or set OMNIROUTE_API_KEY / "
        "config/omniroute.key), then retry. Host-side recovery from the OmniRoute CLI: "
        "`omniroute restart` (or `omniroute serve --daemon`), then `omniroute health`. "
        "No secrets were logged."
    )


def fs_allowed(path: Path) -> bool:
    try:
        rp = os.path.realpath(str(path))
    except Exception:
        return False
    roots = CONFIG.get("filesystem", {}).get("allowed_roots", [str(ROOT)])
    for r in roots:
        rr = os.path.realpath(r)
        if rp == rr or rp.startswith(rr + os.sep):
            return True
    return False


def fs_list(rel_or_abs: str):
    root = Path(CONFIG.get("filesystem", {}).get("allowed_roots", [str(ROOT)])[0])
    base = Path(os.path.realpath(str(root)))
    if not rel_or_abs:
        target = base
    else:
        p = Path(rel_or_abs)
        target = Path(os.path.realpath(str(p if p.is_absolute() else base / p)))
    if not fs_allowed(target):
        return None, "path outside allowed roots"
    if not target.is_dir():
        return None, "not a directory"
    entries = []
    try:
        for child in sorted(target.iterdir(), key=lambda c: (not c.is_dir(), c.name.lower())):
            name = child.name
            if name.startswith(".") or name in ("node_modules", "__pycache__"):
                continue
            try:
                st = child.stat()
                entries.append({
                    "name": name,
                    "type": "dir" if child.is_dir() else "file",
                    "size": st.st_size if child.is_file() else None,
                    "path": str(child),
                })
            except Exception:
                continue
    except Exception as e:
        return None, str(e)
    return {"root": str(base), "path": str(target), "parent": str(target.parent) if str(target) != str(base) else None, "entries": entries}, None


def doc_lookup(name: str):
    allowed = {"README", "CHANGELOG", "REBUILD-MAP", "device-map", "architecture",
               "gap-analysis", "tactical-research", "harness2", "api-research"}
    n = (name or "README").strip()
    if n.endswith(".md"):
        n = n[:-3]
    if n not in allowed:
        return None, "unknown document"
    cands = {
        "README": [ROOT / "README.md"],
        "CHANGELOG": [ROOT / "CHANGELOG.md"],
        "REBUILD-MAP": [ROOT / "docs" / "REBUILD-MAP.md"],
        "device-map": [ROOT / "docs" / "device-map.md"],
        "architecture": [ROOT / "docs" / "ARCHITECTURE.md"],
        "gap-analysis": [ROOT / "docs" / "GAP-ANALYSIS.md"],
        "tactical-research": [ROOT / "docs" / "TACTICAL-RESEARCH.md"],
        "harness2": [ROOT / "docs" / "HARNESS2-INTEGRATION.md"],
        "api-research": [ROOT / "docs" / "API-RESEARCH.md"],
    }[n]
    for p in cands:
        if p.is_file():
            return p.read_text(encoding="utf-8", errors="replace"), None
    return None, "document not found"


# ---- Desk weather (keyless Open-Meteo, cached, graceful offline) ----

WMO_CODES = {
    0: "Clear sky", 1: "Mainly clear", 2: "Partly cloudy", 3: "Overcast",
    45: "Fog", 48: "Depositing rime fog", 51: "Light drizzle", 53: "Moderate drizzle",
    55: "Dense drizzle", 61: "Slight rain", 63: "Moderate rain", 65: "Heavy rain",
    71: "Slight snow", 73: "Moderate snow", 75: "Heavy snow", 80: "Rain showers",
    81: "Moderate rain showers", 82: "Violent rain showers", 95: "Thunderstorm",
    96: "Thunderstorm with slight hail", 99: "Thunderstorm with heavy hail",
}
_WEATHER_CACHE: dict = {"at": 0.0, "data": None, "key": ""}
_AQI_CACHE: dict = {"at": 0.0, "data": {}}
_CPU_SAMPLE: dict = {"at": 0.0, "total": 0, "idle": 0, "pct": None}


def host_telemetry_payload() -> dict:
    """Host CPU/RAM/GPU/memory/battery for browser HUD. Android call/message/notification
    counts are owned solely by the APK's DeviceReport + JarvisNotificationCounter."""
    out = {
        "ok": True, "source": "host", "call_state": "n/a", "call_active": False,
        "message_notifications": None, "notification_count": None, "notification_access": False,
        "notification_listener_bound": False,
        "battery_pct": None, "battery_charging": None,
        "cpu_pct": None, "cpu_cores": os.cpu_count() or 1, "cpu_mhz": None,
        "cpu_arch": platform.machine(),
        "ram_free_mb": None, "ram_total_mb": None, "ram_used_mb": None,
        "gpu_busy_pct": None, "gpu_name": None,
        "heap_used_mb": None, "heap_max_mb": None,
        "storage_free_mb": None, "storage_total_mb": None,
    }
    try:
        with open("/proc/stat", encoding="ascii") as f:
            p = f.readline().split()
        tot = sum(int(x) for x in p[1:9])
        idle = int(p[4]) + (int(p[5]) if len(p) > 5 else 0)
        now = time.time()
        if _CPU_SAMPLE["total"] and now - _CPU_SAMPLE["at"] >= 0.5:
            dt, di = tot - _CPU_SAMPLE["total"], idle - _CPU_SAMPLE["idle"]
            if dt > 0:
                _CPU_SAMPLE["pct"] = round(max(0.0, min(100.0, 100.0 * (1 - di / dt))), 1)
        _CPU_SAMPLE.update({"at": now, "total": tot, "idle": idle})
        out["cpu_pct"] = _CPU_SAMPLE["pct"]
    except Exception:
        pass
    try:
        mhz = Path("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq").read_text().strip()
        out["cpu_mhz"] = round(int(mhz) / 1000)
    except Exception:
        pass
    try:
        mem = {}
        with open("/proc/meminfo", encoding="ascii") as f:
            for line in f:
                k, _, rest = line.partition(":")
                if k in ("MemTotal", "MemAvailable"):
                    mem[k] = int(rest.strip().split()[0]) / 1024.0
        total, avail = mem.get("MemTotal"), mem.get("MemAvailable")
        if total is not None and avail is not None:
            out.update({"ram_total_mb": round(total), "ram_free_mb": round(avail), "ram_used_mb": round(total - avail)})
    except Exception:
        pass
    try:
        rss = None
        with open("/proc/self/status", encoding="ascii") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    rss = round(int(line.split()[1]) / 1024.0)
                    break
        out["heap_used_mb"] = rss
    except Exception:
        pass
    try:
        du = shutil.disk_usage("/")
        out["storage_free_mb"] = round(du.free / 1048576)
        out["storage_total_mb"] = round(du.total / 1048576)
    except Exception:
        pass
    for base in ("/sys/class/drm/card0/device", "/sys/class/drm/card1/device"):
        p = Path(base)
        if p.is_dir():
            try:
                busy = (p / "gpu_busy_percent").read_text().strip()
                out["gpu_busy_pct"] = float(busy)
                out["gpu_name"] = (p / "vendor").read_text().strip() or "GPU"
                break
            except Exception:
                continue
    try:
        bat = Path("/sys/class/power_supply/BAT0")
        out["battery_pct"] = int((bat / "capacity").read_text().strip())
        st = (bat / "status").read_text().strip()
        out["battery_charging"] = st in ("Charging", "Full")
    except Exception:
        pass
    return out


def aqi_payload(lat: float, lon: float) -> dict:
    """Keyless Open-Meteo Air Quality (NEA-inspired AQI/PM readout), 10-min cached."""
    if _AQI_CACHE["data"] and time.time() - _AQI_CACHE["at"] < 600 and _AQI_CACHE["data"].get("key") == f"{lat:.2f},{lon:.2f}":
        return _AQI_CACHE["data"]
    url = ("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" + urllib.parse.quote(str(lat))
           + "&longitude=" + urllib.parse.quote(str(lon)) + "&current=us_aqi,pm2_5,pm10")
    try:
        with urllib.request.urlopen(url, timeout=4) as resp:
            cur = json.loads(resp.read().decode("utf-8", "replace")).get("current") or {}
        aqi = cur.get("us_aqi")
        label = ("Good" if aqi is not None and aqi <= 50 else
                 "Moderate" if aqi is not None and aqi <= 100 else
                 "Unhealthy for sensitive groups" if aqi is not None and aqi <= 150 else
                 "Unhealthy" if aqi is not None else "Unavailable")
        data = {"ok": True, "us_aqi": aqi, "aqi_label": label,
                "pm2_5": cur.get("pm2_5"), "pm10": cur.get("pm10"),
                "provider": "open-meteo air-quality (keyless)", "key": f"{lat:.2f},{lon:.2f}"}
        _AQI_CACHE.update({"at": time.time(), "data": data})
        return data
    except Exception as e:
        return {"ok": False, "aqi_label": "Air quality unavailable",
                "error": f"{type(e).__name__}: {str(e)[:100]}"}


def weather_payload(lat: float | None = None, lon: float | None = None) -> dict:
    cfg = CONFIG.get("weather", {})
    la = float(lat if lat is not None else cfg.get("latitude", 23.93))
    lo = float(lon if lon is not None else cfg.get("longitude", 90.41))
    key = f"{la:.2f},{lo:.2f}"
    ttl = float(cfg.get("cache_seconds", 600))
    with _WEATHER_CACHE_LOCK:
        if _WEATHER_CACHE["data"] and _WEATHER_CACHE["key"] == key and time.time() - _WEATHER_CACHE["at"] < ttl:
            return _WEATHER_CACHE["data"]
    url = ("https://api.open-meteo.com/v1/forecast?latitude=" + urllib.parse.quote(str(la))
           + "&longitude=" + urllib.parse.quote(str(lo))
           + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code"
           + "&timezone=auto")
    try:
        with urllib.request.urlopen(url, timeout=4) as resp:
            obj = json.loads(resp.read().decode("utf-8", "replace"))
        cur = obj.get("current") or {}
        code = int(cur.get("weather_code", -1))
        data = {
            "ok": True, "provider": "open-meteo (keyless)",
            "location": cfg.get("location", "Narsingdi District"),
            "latitude": la, "longitude": lo,
            "timezone": obj.get("timezone"),
            "temperature_c": cur.get("temperature_2m"),
            "feels_like_c": cur.get("apparent_temperature"),
            "humidity_pct": cur.get("relative_humidity_2m"),
            "weather_code": code,
            "condition": WMO_CODES.get(code, "Unknown"),
            "at": now_iso(),
            "cached": False,
        }
        air = aqi_payload(la, lo)
        data.update({k: v for k, v in air.items() if k != "key"})
        with _WEATHER_CACHE_LOCK:
            _WEATHER_CACHE.update({"at": time.time(), "data": data, "key": key})
        return data
    except Exception as e:
        return {"ok": False, "provider": "open-meteo", "location": cfg.get("location", ""),
                "error": f"{type(e).__name__}: {str(e)[:120]}", "condition": "Weather unavailable"}


# ---- Persistent memory & deterministic Skill Forge (prompt templates only) ----

def _load_store(path: Path, key: str) -> list[dict]:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(data, dict) and isinstance(data.get(key), list):
            return [e for e in data[key] if isinstance(e, dict)][:200]
    except Exception:
        pass
    return []


def _save_store(path: Path, key: str, entries: list[dict]) -> None:
    fd, tmp = tempfile.mkstemp(prefix="jarvis-store-", suffix=".json", dir=str(STATE_DIR))
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            json.dump({key: entries}, fh, indent=2)
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp):
            try:
                os.unlink(tmp)
            except OSError:
                pass


def sensitive_content(text: str) -> bool:
    """Guardrail: never persist tokens, keys, Authorization headers, or private keys."""
    return bool(SENSITIVE_RE.search(text or ""))


MEMORY_TIERS = ("short", "working", "long", "semantic")
MEMORY_CATEGORIES = ("note", "fact", "preference", "routine", "security")


def infer_memory_category(value: str) -> str:
    low = value.lower()
    if re.search(r"\b(prefer|favorite|favourite|like|love|always use)\b", low):
        return "preference"
    if re.search(r"\b(every |daily |each morning|each evening|routine|at \d{1,2}(:\d{2})? ?(am|pm))\b", low):
        return "routine"
    if re.search(r"\b(allergic|birthday|address|important|never|remember that)\b", low):
        return "fact"
    return "note"


def memory_add(key: str, value: str, tier: str = "working",
               pin: bool = False, category: str = "") -> tuple[bool, dict, str | None]:
    k = str(key or "").strip()[:64]
    v = str(value or "").strip()[:4096]
    t = str(tier or "working").strip().lower()
    c = str(category or infer_memory_category(v)).strip().lower()
    if any(ch.isspace() and ch != " " for ch in k) or any(ord(ch) < 32 for ch in k) or ".." in k or k.startswith("/"):
        return False, {}, "invalid memory key"
    if not v:
        return False, {}, "memory value is required"
    if t not in MEMORY_TIERS:
        return False, {}, "invalid memory tier"
    if c not in MEMORY_CATEGORIES:
        return False, {}, "invalid memory category"
    if sensitive_content(k) or sensitive_content(v):
        return False, {}, "refused: sensitive-looking content (key, token, or credential)"
    pinned = bool(pin) or t in ("long", "semantic")
    with STORE_LOCK:
        entries = _load_store(MEMORY_FILE, "entries")[:200]
        now = now_iso()
        for e in entries:
            if e.get("key") == k:
                e.update({"value": v, "at": now, "tier": t, "pinned": pinned, "category": c})
                _save_store(MEMORY_FILE, "entries", entries)
                return True, e, None
        entry = {"key": k, "value": v, "at": now, "tier": t,
                 "pinned": pinned, "category": c, "uses": 0}
        entries.append(entry)
        _save_store(MEMORY_FILE, "entries", entries[-200:])
        return True, entry, None


def memory_remove(key: str) -> bool:
    with STORE_LOCK:
        entries = _load_store(MEMORY_FILE, "entries")
        kept = [e for e in entries if e.get("key") != key]
        if len(kept) == len(entries):
            return False
        _save_store(MEMORY_FILE, "entries", kept)
        return True


def skills_add(name: str, prompt: str) -> tuple[bool, dict, str | None]:
    n = str(name or "").strip()[:48]
    p = str(prompt or "").strip()[:2000]
    if not re.fullmatch(r"[A-Za-z0-9 _.-]+", n):
        return False, {}, "invalid skill name"
    if not p:
        return False, {}, "skill prompt is required"
    if sensitive_content(n) or sensitive_content(p):
        return False, {}, "refused: sensitive-looking content (key, token, or credential)"
    with STORE_LOCK:
        entries = _load_store(SKILLS_FILE, "skills")[:50]
        now = now_iso()
        for e in entries:
            if str(e.get("name", "")).lower() == n.lower():
                e.update({"prompt": p, "at": now})
                _save_store(SKILLS_FILE, "skills", entries)
                return True, e, None
        entry = {"name": n, "prompt": p, "at": now, "runs": 0}
        entries.append(entry)
        _save_store(SKILLS_FILE, "skills", entries[-50:])
        return True, entry, None


def skills_remove(name: str) -> bool:
    with STORE_LOCK:
        entries = _load_store(SKILLS_FILE, "skills")
        kept = [e for e in entries if str(e.get("name", "")).lower() != name.lower()]
        if len(kept) == len(entries):
            return False
        _save_store(SKILLS_FILE, "skills", kept)
        return True


SAFETY_POLICY = {
    "model": "Harness² Propose–Probe–Compose + Brahma Evo-inspired, clean-room",
    "code_execution": False,
    "self_modification": "prompt-template revisions only; explicit confirm required; no project code edits",
    "camera_access": False,
    "clipboard_read": False,
    "system_overlay": False,
    "wireless_debugging_activation": False,
    "background_app_force_stop": False,
    "secret_guardrail": True,
    "audio_retention": False,
    "human_in_the_loop": True,
    "tactical_role": "defensive security, red-team, monitoring and authorized repair (docs/TACTICAL-RESEARCH.md)",
    "unified_core": True,
    "identity": "J.A.R.V.I.S. UNIFIED CORE (agents/jarvis.md; tactical.md is a symlink)",
    "user_name": "Sajat Hossain",
    "languages": ["en-GB", "bn-IN"],
    "registers": {
        "jarvis": "calm, precise, composed British register with dry wit",
        "tactical": "cold, terse, evidence-first tactical register; no banter",
    },
    "risk_tiers": {
        "T0_observe": "local read-only probes, automatic and logged",
        "T1_reversible": "memory/skill/UI changes, automatic with backup",
        "T2_modify": "review-before-save draft or skill evolution, explicit confirm required",
        "T3_destructive": "always refused or requires explicit user action outside this API",
    },
    "distillation": "review-only draft from recurring non-sensitive memories; HUD/native review UI requires explicit save via POST /api/skills; never auto-saved",
    "note": "Skills are bounded prompt templates. Evolution proposes a reviewable revision; "
            "nothing is applied without confirm=true, and credential-shaped values are refused.",
}


PPC_UNSAFE_RE = re.compile(
    r"(?i)\b(eval|exec|os\.system|subprocess|shell|rm -rf|sudo|chmod 777|"
    r"bypass|disable|weaken|skip|remove)\b.{0,40}\b(approvals?|consent|privacy|secrets?|credentials?|guardrails?|polic(?:y|ies))\b|"
    r"\b(approvals?|consent|privacy|secrets?|credentials?|guardrails?|polic(?:y|ies))\b.{0,40}\b(bypass|disable|weaken|skip|remove|off)\b|"
    r"\b(eval|exec|os\.system|subprocess|shell|rm -rf|sudo|chmod 777)\b"
)


def _ppc_probe(current: str, candidate: str, ins: str) -> dict:
    """Deterministic evidence probe: no code execution, no model call, no trust in generated code."""
    added = [ln.strip() for ln in candidate.splitlines()
             if ln.strip() and ln.strip() not in {c.strip() for c in current.splitlines()}]
    tokens = [t for t in re.findall(r"[A-Za-z0-9_]{3,}", ins.lower())
              if t not in {"the", "and", "for", "with", "that", "this", "from", "when", "into"}]
    added_text = " ".join(added).lower()
    relevance = round(sum(1 for t in set(tokens) if t in added_text) / max(1, len(set(tokens))), 2)
    retention = 1.0 if all(ln.strip() in candidate for ln in current.splitlines() if ln.strip()) else 0.0
    conciseness = round(max(0.2, 1.0 - max(0, len(" ".join(added)) - 320) / 680), 2)
    dedup = 1.0 if len(added) == len(set(added)) else 0.0
    safe = (not sensitive_content(candidate) and not PPC_UNSAFE_RE.search(candidate)
            and len(candidate) <= 2000)
    score = 0.0 if not safe else round(
        0.35 * retention + 0.35 * relevance + 0.20 * conciseness + 0.10 * dedup, 3)
    return {
        "score": score, "guardrail_safe": safe, "retention": retention,
        "relevance": relevance, "conciseness": conciseness, "dedup": dedup,
        "added_lines": added,
    }


def skills_evolve(name: str, instruction: str, confirm: bool = False, k: int = 2) -> tuple[int, dict]:
    """Harness²-inspired Propose–Probe–Compose over bounded prompt-template skills.

    Propose k general + k domain-specific candidates; probe each against deterministic
    guardrail/retention/relevance/conciseness/dedup evidence; compose one revision from
    the strongest candidates. T2 approval: nothing is applied without confirm=true.
    No code generation, no code execution, no project self-modification.
    """
    n = str(name or "").strip()[:48]
    ins = str(instruction or "").strip()[:1000]
    if not n or not ins:
        return 400, {"ok": False, "error": "name and instruction are required"}
    if sensitive_content(n) or sensitive_content(ins):
        return 400, {"ok": False, "error": "refused: sensitive-looking content"}
    if PPC_UNSAFE_RE.search(ins):
        return 400, {"ok": False, "error": "refused: instruction requests code/shell or weakening guardrails"}
    try:
        k = max(1, min(3, int(k)))
    except (TypeError, ValueError):
        k = 2
    with STORE_LOCK:
        entries = _load_store(SKILLS_FILE, "skills")
    skill = next((s for s in entries if str(s.get("name", "")).lower() == n.lower()), None)
    if skill is None:
        return 404, {"ok": False, "error": "unknown skill"}
    current = str(skill.get("prompt", ""))

    # Propose: general and domain-specific candidates (parallel recursion, k probes per side).
    general = [f"{current}\n- {ins}".strip()]
    if k >= 2:
        general.append(f"{current}\n- Guideline: {ins}".strip())
    if k >= 3:
        general.append(f"{current}\n- Always: {ins} (preserve T0–T3 consent and secret guardrails).".strip())
    domain = [f"{current}\n- Evidence-first: {ins}; state finding, proof, exact fix.".strip()]
    if k >= 2:
        domain.append(f"{current}\n- Task check: {ins}; verify with local read-only evidence.".strip())
    if k >= 3:
        domain.append(f"{current}\n- Tactical note: {ins}; never weaken approvals, privacy, or secrets.".strip())

    evidence = []
    for dim, cands in (("general", general[:k]), ("domain", domain[:k])):
        for idx, cand in enumerate(cands, 1):
            probe = _ppc_probe(current, cand, ins)
            evidence.append({"id": f"{dim}-{idx}", "dimension": dim, **probe})

    # Compose: strongest surviving general + domain candidate, deduplicated into one revision.
    best = {}
    for e in evidence:
        if not e["guardrail_safe"]:
            continue
        dim = e["dimension"]
        if dim not in best or e["score"] > best[dim]["score"]:
            best[dim] = e
    if not best:
        return 400, {"ok": False, "error": "refused: no candidate passed guardrail probes"}
    composed_lines = [ln for ln in current.splitlines() if ln.strip()]
    for dim in ("general", "domain"):
        for ln in best.get(dim, {}).get("added_lines", []):
            if ln not in composed_lines:
                composed_lines.append(ln)
    proposal = "\n".join(composed_lines).strip()[:2000]
    probe_final = _ppc_probe(current, proposal, ins)
    if not probe_final["guardrail_safe"] or not probe_final["retention"]:
        return 400, {"ok": False, "error": "refused: composed revision failed guardrail probes"}

    review = {
        "ok": True, "review": True, "skill": n, "applied": False,
        "engine": "Harness²-inspired Propose–Probe–Compose (prompt templates only)",
        "k": k, "current_prompt": current, "proposed_prompt": proposal,
        "composed_prompt": proposal, "adopted": [e["id"] for e in best.values()],
        "evidence": [{k2: v for k2, v in e.items() if k2 != "added_lines"} for e in evidence],
        "composed_score": probe_final["score"],
        "hint": "call again with confirm=true to apply this T2-approved reviewable revision",
    }
    if not confirm:
        return 200, review

    with STORE_LOCK:
        entries = _load_store(SKILLS_FILE, "skills")
        for s in entries:
            if str(s.get("name", "")).lower() == n.lower():
                revs = s.get("revisions") or []
                revs.append({"at": now_iso(), "from": current, "to": proposal,
                             "instruction": ins, "engine": review["engine"],
                             "adopted": review["adopted"], "composed_score": probe_final["score"]})
                s["prompt"] = proposal
                s["revisions"] = revs[-10:]
                s["evolved_at"] = now_iso()
                skill = s
                break
        _save_store(SKILLS_FILE, "skills", entries)
    review.update({"review": False, "applied": True, "prompt": proposal,
                   "revisions": len(skill.get("revisions") or [])})
    return 200, review


DISTILL_GUARD_RE = re.compile(
    r"(?i)\b(approv|consent|privacy|secret|credential|guardrail|password|otp|payment|card|money|bank|security)\b"
)


def skills_distill(name: str = "", min_uses: int = 2) -> tuple[int, dict]:
    """Guarded collective distillation: recurring proven memories -> T2 skill *draft*.

    Never auto-creates or auto-applies a skill. Cites memory keys + use counts only;
    refuses memories touching approvals, privacy, secrets, money, or security.
    """
    try:
        min_uses = max(1, min(20, int(min_uses)))
    except (TypeError, ValueError):
        min_uses = 2
    with STORE_LOCK:
        entries = _load_store(MEMORY_FILE, "entries")
    candidates = [e for e in entries
                  if int(e.get("uses", 0)) >= min_uses
                  and not DISTILL_GUARD_RE.search(str(e.get("key", "")) + " " + str(e.get("value", "")))
                  and not sensitive_content(str(e.get("key", "")) + " " + str(e.get("value", "")))
                  and not PPC_UNSAFE_RE.search(str(e.get("value", "")))]
    if not candidates:
        return 200, {"ok": True, "review": True, "applied": False, "drafts": [],
                     "engine": "Guarded collective distillation (T2 draft)",
                     "reason": f"no safe recurring memories with uses >= {min_uses}"}
    candidates.sort(key=lambda e: (-int(e.get("uses", 0)), str(e.get("key", ""))))
    lines = ["Apply only verified local evidence. Preserve T0–T3 approvals, privacy, and secret guardrails."]
    evidence = []
    for e in candidates[:12]:
        key = str(e.get("key", ""))[:64]
        val = re.sub(r"\s+", " ", str(e.get("value", "")).strip())[:240]
        rule = f"- [{key}] {val}"
        if sensitive_content(rule) or PPC_UNSAFE_RE.search(rule) or DISTILL_GUARD_RE.search(rule):
            continue
        lines.append(rule)
        evidence.append({"key": key, "uses": int(e.get("uses", 0)),
                         "category": e.get("category"), "tier": e.get("tier")})
    draft_name = str(name or "").strip()[:48]
    if draft_name and not re.fullmatch(r"[A-Za-z0-9 _.-]+", draft_name):
        return 400, {"ok": False, "error": "invalid skill name"}
    if not evidence:
        return 200, {"ok": True, "review": True, "applied": False, "drafts": [],
                     "engine": "Guarded collective distillation (T2 draft)",
                     "reason": "all recurring memories failed guardrail probes"}
    prompt = "\n".join(lines).strip()[:2000]
    # Guardrail probe against the base prompt ensures no weakening rule slipped through.
    probe = _ppc_probe(lines[0], prompt, " ".join(e["key"] for e in evidence))
    if not probe["guardrail_safe"]:
        return 400, {"ok": False, "error": "refused: distilled draft failed guardrail probes"}
    return 200, {
        "ok": True, "review": True, "applied": False,
        "engine": "Guarded collective distillation (T2 draft)",
        "suggested_name": draft_name or ("distilled-" + time.strftime("%Y%m%d-%H%M%S")),
        "prompt": prompt, "evidence": evidence, "composed_score": probe["score"],
        "hint": "review first; save explicitly via /api/skills, then evolve via /api/skills/evolve (T2 confirm)",
    }


def send_json(handler: BaseHTTPRequestHandler, code: int, payload) -> None:
    body = json.dumps(payload, indent=2).encode("utf-8")
    handler.send_response(code)
    handler.send_header("Content-Type", "application/json; charset=utf-8")
    handler.send_header("Content-Length", str(len(body)))
    handler.send_header("Cache-Control", "no-store")
    handler.send_header("Access-Control-Allow-Origin", "*")
    if getattr(handler, "close_connection", False):
        handler.send_header("Connection", "close")
    handler.end_headers()
    handler.wfile.write(body)


def send_text(handler: BaseHTTPRequestHandler, code: int, text: str, ctype: str = "text/plain; charset=utf-8") -> None:
    body = text.encode("utf-8")
    handler.send_response(code)
    handler.send_header("Content-Type", ctype)
    handler.send_header("Content-Length", str(len(body)))
    handler.send_header("Cache-Control", "no-store")
    handler.send_header("Access-Control-Allow-Origin", "*")
    if getattr(handler, "close_connection", False):
        handler.send_header("Connection", "close")
    handler.end_headers()
    handler.wfile.write(body)


def send_file(handler: BaseHTTPRequestHandler, path: Path) -> None:
    if not path.is_file():
        send_text(handler, 404, "not found")
        return
    data = path.read_bytes()
    ext = path.suffix.lower()
    ctype = {
        ".html": "text/html; charset=utf-8",
        ".css": "text/css; charset=utf-8",
        ".js": "text/javascript; charset=utf-8",
        ".json": "application/json; charset=utf-8",
        ".svg": "image/svg+xml",
        ".png": "image/png",
        ".md": "text/markdown; charset=utf-8",
        ".txt": "text/plain; charset=utf-8",
    }.get(ext, "application/octet-stream")
    handler.send_response(200)
    handler.send_header("Content-Type", ctype)
    handler.send_header("Content-Length", str(len(data)))
    handler.send_header("Cache-Control", "no-store")
    handler.send_header("Access-Control-Allow-Origin", "*")
    handler.end_headers()
    handler.wfile.write(data)


SPA_PAGES = {
    "/", "/index.html",
    # All .html routes referenced by the JARVIS APK (deck.agent.app).
    # Legacy page names render the unified HUD instead of 404.
    "/agent.html", "/agents.html", "/audit.html", "/chat.html",
    "/companion.html", "/companionbriefing.html", "/companiondigest.html",
    "/companionprofile.html", "/context.html", "/crdt.html", "/docs.html",
    "/fs.html", "/history.html", "/hub.html", "/local.html", "/logs.html",
    "/mcp.html", "/metrics.html", "/mining.html", "/mobile-bar.html",
    "/mobilebar.html", "/models.html", "/modelstest.html", "/oc.html",
    "/providers.html", "/queue.html", "/remote.html", "/selfcheck.html",
    "/selfhealerrors.html", "/selfheallast.html", "/selfhealstatus.html",
    "/selfupdatecheck.html", "/sessions.html", "/settings.html",
    "/skills.html", "/spend.html", "/sync.html", "/term.html",
    "/traces.html", "/usage.html", "/usagedaily.html", "/usagemodels.html",
    "/version.html", "/voice.html", "/voiceturn.html", "/wake-watch.html",
    "/wakewatch.html", "/work.html",
}


# ---- Audit trail, undo stack & human-in-the-loop approvals ----

AUDIT_FILE = STATE_DIR / "audit.jsonl"
UNDO_FILE = STATE_DIR / "undo.json"
APPROVALS_FILE = STATE_DIR / "approvals.json"
DESK_FILE = STATE_DIR / "desk.json"
APPROVAL_LOCK = threading.RLock()


def audit_log(action: str, tier: str, detail: str, outcome: str) -> None:
    try:
        rec = {"at": now_iso(), "action": action, "tier": tier,
               "detail": str(detail)[:240], "outcome": outcome}
        with STORE_LOCK:
            with AUDIT_FILE.open("a", encoding="utf-8") as fh:
                fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
            lines = AUDIT_FILE.read_text(encoding="utf-8", errors="replace").splitlines()
            if len(lines) > 500:
                AUDIT_FILE.write_text("\n".join(lines[-500:]) + "\n", encoding="utf-8")
    except Exception:
        pass


def audit_tail(limit: int = 50) -> list[dict]:
    try:
        lines = AUDIT_FILE.read_text(encoding="utf-8", errors="replace").splitlines()
        out = []
        for line in lines[-max(1, min(200, limit)):]:
            try:
                out.append(json.loads(line))
            except Exception:
                continue
        return list(reversed(out))
    except Exception:
        return []


def undo_push(entry: dict) -> None:
    with STORE_LOCK:
        items = _load_store(UNDO_FILE, "entries")[-49:]
        items.append({**entry, "at": now_iso()})
        _save_store(UNDO_FILE, "entries", items)


def undo_pop() -> dict | None:
    with STORE_LOCK:
        items = _load_store(UNDO_FILE, "entries")
        if not items:
            return None
        entry = items.pop()
        _save_store(UNDO_FILE, "entries", items)
        return entry


def approvals_list() -> list[dict]:
    with APPROVAL_LOCK:
        items = _load_store(APPROVALS_FILE, "approvals")
        now = time.time()
        pending = [a for a in items if a.get("status") == "pending" and float(a.get("expires", 0)) > now]
        if len(pending) != len(items):
            _save_store(APPROVALS_FILE, "approvals", pending[-50:])
        return pending[-50:]


def approval_create(action: str, tier: str, detail: str, ttl: int = 300) -> dict:
    with APPROVAL_LOCK:
        items = approvals_list()
        entry = {"id": f"apr-{int(time.time() * 1000)}", "action": action,
                 "tier": tier, "detail": str(detail)[:300], "status": "pending",
                 "expires": time.time() + ttl, "at": now_iso()}
        items.append(entry)
        _save_store(APPROVALS_FILE, "approvals", items[-50:])
        audit_log(action, tier, detail, "pending-approval")
        return entry


def approval_respond(aid: str, decision: str) -> tuple[int, dict]:
    if decision not in ("allow", "deny"):
        return 400, {"ok": False, "error": "decision must be allow or deny"}
    with APPROVAL_LOCK:
        items = approvals_list()
        for a in items:
            if a.get("id") == aid:
                a["status"] = "approved" if decision == "allow" else "denied"
                a["responded_at"] = now_iso()
                _save_store(APPROVALS_FILE, "approvals", items)
                audit_log(a.get("action", "approval"), a.get("tier", "T2"),
                          f"{aid} {decision}", "approved" if decision == "allow" else "denied")
                return 200, {"ok": True, "approval": a}
    return 404, {"ok": False, "error": "unknown or expired approval"}


def send_sse(handler: BaseHTTPRequestHandler, event: str, data) -> None:
    payload = json.dumps(data, ensure_ascii=False) if not isinstance(data, str) else data
    handler.wfile.write(f"event: {event}\ndata: {payload}\n\n".encode("utf-8"))
    handler.wfile.flush()


class Handler(BaseHTTPRequestHandler):
    server_version = f"{SERVER_NAME}/{SERVER_VERSION}"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stdout.write("%s [%s] %s\n" % (self.log_date_time_string(), self.client_address[0], fmt % args))
        sys.stdout.flush()

    def handle_one_request(self):
        # Speculative/preconnected clients (WebView, Android probes) can reset
        # before sending a request line; don't dump a traceback for that noise.
        try:
            super().handle_one_request()
        except (ConnectionResetError, BrokenPipeError):
            self.close_connection = True

    def _read_body(self, limit: int | None = None) -> bytes:
        limit = limit or int(CONFIG.get("max_body_bytes", 8 * 1024 * 1024))
        try:
            n = int(self.headers.get("Content-Length", "0") or "0")
        except ValueError:
            n = 0
        if n <= 0:
            return b""
        if n > limit:
            # Avoid keep-alive desync: we will not consume the full body.
            self.close_connection = True
            n = limit
        return self.rfile.read(n)

    def _json_body(self) -> dict:
        raw = self._read_body()
        if not raw:
            return {}
        try:
            obj = json.loads(raw.decode("utf-8", "replace"))
            return obj if isinstance(obj, dict) else {}
        except Exception:
            return {}

    def _stt_error(self, status: int, code: str, message: str) -> tuple[int, dict]:
        return status, {"ok": False, "provider": "hex", "code": code, "error": message, "audio_retained": False}

    def _read_audio_payload(self, qs: dict):
        """Parse raw audio or JSON base64 audio for /api/voice/transcribe."""
        stt = CONFIG.get("stt", {})
        limit = int(stt.get("max_audio_bytes", 10 * 1024 * 1024))
        max_body = int(limit * 4 / 3) + 65536
        try:
            n = int(self.headers.get("Content-Length", "0") or "0")
        except ValueError:
            n = 0
        if n > max_body:
            self.close_connection = True
            return None, "", "", self._stt_error(413, "too-large", f"audio exceeds {limit} bytes")
        raw = self.rfile.read(n) if n > 0 else b""
        ctype = (self.headers.get("Content-Type") or "").lower()
        filename = (qs.get("filename") or [""])[0] or self.headers.get("X-Audio-Filename", "")
        language = (qs.get("language") or [""])[0] or self.headers.get("X-Language", "")
        if not raw:
            return None, "", "", self._stt_error(400, "empty-audio", "audio body is empty")
        if "application/json" in ctype or raw.lstrip()[:1] == b"{":
            try:
                body = json.loads(raw.decode("utf-8", "replace"))
            except Exception:
                return None, "", "", self._stt_error(400, "bad-json", "invalid JSON body")
            if not isinstance(body, dict):
                return None, "", "", self._stt_error(400, "bad-json", "JSON body must be an object")
            filename = str(body.get("filename") or body.get("name") or filename)
            language = str(body.get("language") or language)
            b64 = body.get("audio_base64") or body.get("audio_b64") or body.get("audio")
            if not b64:
                return None, "", "", self._stt_error(400, "missing-audio", "audio_base64, audio_b64 or audio is required")
            try:
                audio = decode_audio_b64(b64)
            except Exception:
                return None, "", "", self._stt_error(400, "bad-audio", "invalid base64 audio")
        else:
            audio = raw
        if not audio:
            return None, "", "", self._stt_error(400, "empty-audio", "audio is empty after decoding")
        if len(audio) > limit:
            return None, "", "", self._stt_error(413, "too-large", f"audio exceeds {limit} bytes")
        return audio, str(filename or "")[:200], str(language or "").strip()[:16], None

    def do_DELETE(self):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        qs = urllib.parse.parse_qs(parsed.query)
        try:
            if path == "/api/memory":
                key = (qs.get("key") or [""])[0]
                old = None
                with STORE_LOCK:
                    entries = _load_store(MEMORY_FILE, "entries")
                    old = next((e for e in entries if e.get("key") == key), None)
                ok = memory_remove(key) if key else False
                if ok and old:
                    undo_push({"kind": "memory-restore", "entry": old})
                audit_log("memory-delete", "T1_reversible", key, "removed" if ok else "not-found")
                with STORE_LOCK:
                    entries = _load_store(MEMORY_FILE, "entries")
                send_json(self, 200 if ok else 404, {"ok": ok, "count": len(entries)})
                return
            if path == "/api/skills":
                name = (qs.get("name") or [""])[0]
                with STORE_LOCK:
                    skills = _load_store(SKILLS_FILE, "skills")
                    old = next((s for s in skills if str(s.get("name", "")).lower() == name.lower()), None)
                ok = skills_remove(name) if name else False
                if ok and old:
                    undo_push({"kind": "skill-restore", "entry": old})
                audit_log("skill-delete", "T1_reversible", name, "removed" if ok else "not-found")
                with STORE_LOCK:
                    skills = _load_store(SKILLS_FILE, "skills")
                send_json(self, 200 if ok else 404, {"ok": ok, "count": len(skills)})
                return
            if path == "/api/desk/tasks":
                tid = (qs.get("id") or [""])[0]
                with STORE_LOCK:
                    items = _load_store(DESK_FILE, "tasks")
                    kept = [t for t in items if t.get("id") != tid]
                ok = len(kept) != len(items)
                if ok:
                    with STORE_LOCK:
                        _save_store(DESK_FILE, "tasks", kept)
                audit_log("desk-task-delete", "T1_reversible", tid, "removed" if ok else "not-found")
                return send_json(self, 200 if ok else 404, {"ok": ok})
            if path == "/api/desk/notes":
                nid = (qs.get("id") or [""])[0]
                with STORE_LOCK:
                    items = _load_store(DESK_FILE, "notes")
                    kept = [n for n in items if n.get("id") != nid]
                ok = len(kept) != len(items)
                if ok:
                    with STORE_LOCK:
                        _save_store(DESK_FILE, "notes", kept)
                return send_json(self, 200 if ok else 404, {"ok": ok})
            send_json(self, 404, {"ok": False, "error": "not found", "path": path})
        except Exception as e:
            send_json(self, 500, {"ok": False, "error": f"{type(e).__name__}: {str(e)[:200]}"})

    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type, Authorization")
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        qs = urllib.parse.parse_qs(parsed.query)

        try:
            if path in SPA_PAGES:
                send_file(self, ROOT / "ui" / "index.html")
                return
            if path == "/ui/vendor/orb-core.js":
                send_file(self, ROOT / "ui" / "node_modules" / "@yogesharc" / "thinking-orbs" / "dist" / "orb-core.js")
                return
            if path == "/ui/vendor/shapes.js":
                send_file(self, ROOT / "ui" / "node_modules" / "@yogesharc" / "thinking-orbs" / "dist" / "shapes.js")
                return
            if path == "/ui/vendor/renders.js":
                send_file(self, ROOT / "ui" / "node_modules" / "@yogesharc" / "thinking-orbs" / "dist" / "renders.js")
                return
            if path.startswith("/ui/"):
                rel = path[len("/ui/"):]
                target = (ROOT / "ui" / rel).resolve()
                if not str(target).startswith(str((ROOT / "ui").resolve()) + os.sep) and target != (ROOT / "ui").resolve():
                    send_text(self, 403, "forbidden")
                    return
                send_file(self, target)
                return

            if path == "/api/health":
                send_json(self, 200, health_payload(force="force" in qs))
                return
            if path == "/api/status":
                send_json(self, 200, {"ok": True, "orb": orb_payload(), "voice": voice_payload()})
                return
            if path == "/api/state":
                send_json(self, 200, {"ok": True, "orb": orb_payload()})
                return
            if path == "/api/briefing":
                hour = time.localtime().tm_hour
                salute = "Good morning, sir." if hour < 12 else ("Good afternoon, sir." if hour < 18 else "Good evening, sir.")
                svc = probe_services()
                issues = [k for k, s in svc.items() if s.get("state") not in ("ok", "auth-required")]
                stt = stt_payload()
                with STORE_LOCK:
                    entries = _load_store(MEMORY_FILE, "entries")
                pinned = sorted([e for e in entries if e.get("pinned")],
                    key=lambda e: int(e.get("uses", 0)), reverse=True)[:5]
                suggestions = []
                if "omniroute" in issues:
                    suggestions.append("OmniRoute is unresponsive — run `omniroute restart --port 20128` on the host.")
                if stt.get("state") != "ok":
                    suggestions.append("Local Hex STT is not ready — check binary and Parakeet model.")
                if not suggestions:
                    suggestions.append("All critical paths nominal. Awaiting your instruction, sir.")
                send_json(self, 200, {
                    "ok": True, "time": now_iso(), "salutation": salute,
                    "context": {"time_hour": hour, "orb": orb_payload(), "voice": voice_payload()},
                    "services": svc, "issues": issues,
                    "pinned_memories": pinned,
                    "suggestions": suggestions,
                    "tone": "calm, precise, composed British register — honest diagnostics only",
                })
                return
            if path == "/api/events":
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream; charset=utf-8")
                self.send_header("Cache-Control", "no-cache")
                self.send_header("Connection", "close")
                self.send_header("Access-Control-Allow-Origin", "*")
                self.end_headers()
                try:
                    for _ in range(90):  # bounded 6-minute stream; client auto-reconnects
                        with STORE_LOCK:
                            tasks = _load_store(DESK_FILE, "tasks")
                        send_sse(self, "tick", {
                            "at": now_iso(),
                            "orb": orb_payload(),
                            "approvals": len(approvals_list()),
                            "audit": audit_tail(1),
                            "tasks_open": sum(1 for t in tasks if not t.get("done")),
                        })
                        time.sleep(4)
                except (BrokenPipeError, ConnectionResetError):
                    pass
                return
            if path == "/api/desk":
                with STORE_LOCK:
                    tasks = _load_store(DESK_FILE, "tasks")
                    notes = _load_store(DESK_FILE, "notes")
                send_json(self, 200, {"ok": True, "tasks": tasks[-100:], "notes": notes[-100:]})
                return
            if path == "/api/device/telemetry":
                send_json(self, 200, host_telemetry_payload())
                return
            if path == "/api/weather":
                try:
                    lat = float((qs.get("lat") or [""])[0]) if qs.get("lat") else None
                    lon = float((qs.get("lon") or [""])[0]) if qs.get("lon") else None
                except ValueError:
                    lat = lon = None
                send_json(self, 200, weather_payload(lat, lon))
                return
            if path == "/api/index":
                q = (qs.get("q") or [""])[0]
                try:
                    limit = max(1, min(20, int((qs.get("limit") or ["8"])[0])))
                except ValueError:
                    limit = 8
                send_json(self, 200, mcu_core.search(ROOT, q, limit))
                return
            if path == "/api/context":
                q = (qs.get("q") or [""])[0]
                hits = mcu_core.search(ROOT, q, 5).get("hits", [])
                with STORE_LOCK:
                    memories = sorted(_load_store(MEMORY_FILE, "entries"),
                        key=lambda e: (bool(e.get("pinned")), int(e.get("uses", 0))), reverse=True)[:5]
                svc = probe_services()
                send_json(self, 200, {
                    "ok": True, "query": q,
                    "mode": "V3Code-inspired hybrid retrieval (TF-IDF + lexical + path bonus)",
                    "index_hits": hits, "pinned_memories": memories,
                    "context_bridge": mcu_core.context_symbols(ROOT, q, 10),
                    "stack": {k: v.get("state") for k, v in svc.items()},
                    "orb": orb_payload(),
                })
                return
            if path == "/api/audit":
                try:
                    limit = max(1, min(200, int((qs.get("limit") or ["50"])[0])))
                except ValueError:
                    limit = 50
                entries = audit_tail(limit)
                send_json(self, 200, {"ok": True, "count": len(entries), "entries": entries})
                return
            if path == "/api/undo":
                with STORE_LOCK:
                    items = _load_store(UNDO_FILE, "entries")
                send_json(self, 200, {"ok": True, "count": len(items), "entries": items[-50:]})
                return
            if path == "/api/approvals":
                items = approvals_list()
                send_json(self, 200, {"ok": True, "count": len(items), "approvals": items,
                                      "policy": SAFETY_POLICY.get("risk_tiers")})
                return
            if path == "/api/cyber/scan":
                send_json(self, 200, mcu_core.cyber_scan(ROOT))
                return
            if path == "/api/stack/map":
                svc = probe_services()
                send_json(self, 200, {
                    "ok": True, "name": SERVER_NAME, "version": SERVER_VERSION,
                    "identity": "J.A.R.V.I.S. UNIFIED CORE",
                    "theme": "MCU · Mark VII / Mark LV",
                    "canonical_owners": {
                        "V3Code-inspired": {
                            "role": "memory, hybrid index, cyber scan, gated drafts in mcu_core.py + server.py",
                            "endpoints": ["/api/memory", "/api/index", "/api/context", "/api/cyber/scan", "/api/draft"],
                            "code_execution": False,
                        },
                        "iCode": {
                            "role": "MCP tool plane, phone control, canonical agent runtime",
                            "mcp": "http://127.0.0.1:33609/mcp",
                            "state": (svc.get("icode_mcp") or {}).get("state"),
                        },
                        "Termux": {
                            "role": "host OmniRoute CLI, bridge, recovery scripts (host /data owned)",
                            "omniroute": "http://127.0.0.1:20128",
                            "omniroute_state": (svc.get("omniroute") or {}).get("state"),
                            "bridge": "http://127.0.0.1:8788",
                            "recovery": "bash /sdcard/Download/termux-config/jarvis_recover.sh",
                        },
                        "APK": {
                            "role": "com.ironjarvis.deck native MCU core + arc-reactor HUD",
                            "server": "http://127.0.0.1:8099/",
                        },
                        "Hex STT": {
                            "role": "canonical local speech-to-text",
                            "state": stt_payload().get("state"),
                        },
                        "Harness2": {
                            "role": "recursive harness optimization via canonical OpenCode executor; no second agent runtime",
                            "path": "projects/harness2",
                            "cli": "/usr/local/bin/harness2",
                            "demo_verified": True,
                        },
                        "OmniRoute CLI": {
                            "role": "single canonical model gateway CLI (v3.8.56) and one XDG config dir",
                            "cli": "/usr/local/bin/omniroute",
                            "url": "http://127.0.0.1:20128",
                        },
                    },
                    "policy": SAFETY_POLICY,
                })
                return
            if path == "/api/orbs":
                send_json(self, 200, {"ok": True, "orb_map": ORB_MAP, "orb_variants": ORB_VARIANTS})
                return
            if path == "/api/services":
                svc = probe_services(force=True)
                send_json(self, 200, {"ok": True, "services": svc})
                return
            if path == "/api/agents":
                out = {}
                for k, meta in CONFIG.get("agents", {}).items():
                    out[k] = {"role": meta.get("role"), "file": meta.get("file")}
                send_json(self, 200, {"ok": True, "agents": out})
                return
            if path == "/api/memory":
                with STORE_LOCK:
                    entries = _load_store(MEMORY_FILE, "entries")
                tier = (qs.get("tier") or [""])[0].strip().lower()
                if tier:
                    entries = [e for e in entries if e.get("tier", "working") == tier]
                if (qs.get("pinned") or [""])[0] in ("1", "true", "yes"):
                    entries = [e for e in entries if e.get("pinned")]
                ranked = sorted(entries, key=lambda e: (bool(e.get("pinned")), int(e.get("uses", 0))), reverse=True)
                counts = {t: sum(1 for e in entries if e.get("tier", "working") == t) for t in MEMORY_TIERS}
                send_json(self, 200, {"ok": True, "entries": ranked, "count": len(ranked), "tiers": counts})
                return
            if path == "/api/skills":
                with STORE_LOCK:
                    skills = _load_store(SKILLS_FILE, "skills")
                send_json(self, 200, {"ok": True, "skills": skills, "count": len(skills),
                                      "mode": "prompt templates (no code execution)"})
                return
            if path == "/api/policy":
                send_json(self, 200, {"ok": True, **SAFETY_POLICY})
                return
            if path == "/api/chat":
                with CHAT_LOCK:
                    msgs = list(CHAT_HISTORY[-100:])
                send_json(self, 200, {"ok": True, "messages": msgs, "gateway": CONFIG.get("gateway", {}).get("base_url")})
                return
            if path == "/api/voice/wake-watch":
                send_json(self, 200, {"ok": True, **voice_payload()})
                return
            if path == "/api/voice":
                send_json(self, 200, {"ok": True, **voice_payload()})
                return
            if path == "/api/stt":
                send_json(self, 200, {"ok": True, **stt_payload()})
                return
            if path == "/api/selfheal/status":
                svc = probe_services(force=True)
                issues = [s for s in svc.values() if s.get("state") not in ("ok", "auth-required")]
                payload = {
                    "ok": True,
                    "time": now_iso(),
                    "checked": len(svc),
                    "healthy": len(svc) - len(issues),
                    "issues": issues,
                    "services": svc,
                    "self_service": {"state": "ok", "url": f"http://{CONFIG.get('host')}:{CONFIG.get('port')}"},
                }
                _SELFHEAL_LAST.clear()
                _SELFHEAL_LAST.update(payload)
                try:
                    (STATE_DIR / "selfheal.json").write_text(json.dumps(payload, indent=2), encoding="utf-8")
                except Exception:
                    pass
                send_json(self, 200, payload)
                return
            if path == "/api/selfheal/last":
                if _SELFHEAL_LAST:
                    send_json(self, 200, {"ok": True, "last": _SELFHEAL_LAST})
                    return
                p = STATE_DIR / "selfheal.json"
                if p.is_file():
                    try:
                        send_json(self, 200, {"ok": True, "last": json.loads(p.read_text(encoding="utf-8"))})
                        return
                    except Exception:
                        pass
                send_json(self, 200, {"ok": True, "last": None, "hint": "call /api/selfheal/status first"})
                return
            if path == "/api/docs":
                name = (qs.get("name") or ["README"])[0]
                text, err = doc_lookup(name)
                if err is not None:
                    send_json(self, 404, {"ok": False, "error": err})
                    return
                send_text(self, 200, text)
                return
            if path == "/api/fs/list":
                p = (qs.get("path") or [""])[0]
                data, err = fs_list(p)
                if err is not None:
                    send_json(self, 400, {"ok": False, "error": err})
                    return
                send_json(self, 200, {"ok": True, **data})
                return
            if path == "/api/skydive/status":
                send_json(self, 200, {
                    "ok": True,
                    "adapter": "scripts/skydive_android.py",
                    "cli": "iron-jarvis skydive",
                    "mode": "dry-run (--execute required for actions)",
                })
                return
            if path == "/api/skydive/observe":
                try:
                    proc = subprocess.run(
                        [sys.executable, str(ROOT / "scripts" / "skydive_android.py"), "observe"],
                        capture_output=True, text=True, timeout=15,
                    )
                    send_json(self, 200 if proc.returncode == 0 else 502, {
                        "ok": proc.returncode == 0,
                        "screen": proc.stdout[:8000],
                        "error": proc.stderr[:400] if proc.returncode else None,
                    })
                except Exception as e:
                    send_json(self, 502, {"ok": False, "error": f"{type(e).__name__}: {str(e)[:200]}"})
                return
            if path == "/api/version":
                send_json(self, 200, {"ok": True, "name": SERVER_NAME, "version": SERVER_VERSION})
                return
            send_json(self, 404, {"ok": False, "error": "not found", "path": path})
        except BrokenPipeError:
            pass
        except Exception as e:
            try:
                send_json(self, 500, {"ok": False, "error": f"{type(e).__name__}: {str(e)[:200]}"})
            except Exception:
                pass

    def do_POST(self):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        qs = urllib.parse.parse_qs(parsed.query)
        try:
            if path == "/api/state":
                body = self._json_body()
                state = str(body.get("state", "")).strip()
                detail = str(body.get("detail", ""))[:300] or f"state set to {state}"
                if not set_orb_state(state, detail, source="api"):
                    send_json(self, 400, {"ok": False, "error": "invalid state", "allowed": sorted(VALID_STATES)})
                    return
                send_json(self, 200, {"ok": True, "orb": orb_payload()})
                return

            if path == "/api/voice/wake-watch/feed-audio":
                raw = self._read_body()
                t = time.time()
                with STATE_LOCK:
                    WAKE["chunks"] += 1
                    WAKE["bytes"] += len(raw)
                    WAKE["last_feed_at"] = t
                    WAKE["last_feed_code"] = 200
                    listening = WAKE["enabled"]
                self.send_response(200)
                body = json.dumps({"ok": True, "received_bytes": len(raw), "chunks": WAKE["chunks"], "bytes": WAKE["bytes"], "listening": listening, "stored": False}).encode()
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(body)))
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                self.wfile.write(body)
                return

            if path == "/api/voice/wake-watch":
                body = self._json_body()
                with STATE_LOCK:
                    if "enabled" in body:
                        WAKE["enabled"] = bool(body["enabled"])
                    if "wake_word" in body and str(body["wake_word"]).strip():
                        WAKE["wake_word"] = str(body["wake_word"]).strip()[:40]
                send_json(self, 200, {"ok": True, **voice_payload()})
                return

            if path == "/api/voice/wake":
                t = time.time()
                with STATE_LOCK:
                    WAKE["last_wake_at"] = t
                set_orb_state("working", "Wake word detected", source="voice")
                send_json(self, 200, {"ok": True, "wake_at": t, **voice_payload()})
                return

            if path == "/api/voice/transcribe":
                audio, filename, language, err = self._read_audio_payload(qs)
                if err:
                    send_json(self, err[0], err[1])
                    return
                ok_stt, res = transcribe_audio(audio, filename=filename, language=language)
                if ok_stt:
                    send_json(self, 200, res)
                else:
                    code = res.get("code")
                    status = {
                        "too-large": 413, "empty-audio": 400, "stt-unavailable": 503,
                        "model-missing": 503, "timeout": 504,
                    }.get(code, 502)
                    send_json(self, status, res)
                return

            if path in ("/api/chat", "/api/voice/turn"):
                is_voice_turn = path == "/api/voice/turn"
                body: dict = {}
                audio = None
                filename = ""
                language = ""
                if is_voice_turn:
                    stt_limit = int(CONFIG.get("stt", {}).get("max_audio_bytes", 10 * 1024 * 1024))
                    max_body = int(stt_limit * 4 / 3) + 65536
                    try:
                        n = int(self.headers.get("Content-Length", "0") or "0")
                    except ValueError:
                        n = 0
                    if n > max_body:
                        self.close_connection = True
                        send_json(self, 413, {"ok": False, "error": f"request exceeds {max_body} bytes", "code": "too-large"})
                        return
                    raw = self.rfile.read(n) if n > 0 else b""
                    ctype = (self.headers.get("Content-Type") or "").lower()
                    if "application/json" in ctype or raw.lstrip()[:1] == b"{":
                        try:
                            parsed_body = json.loads(raw.decode("utf-8", "replace")) if raw else {}
                        except Exception:
                            parsed_body = {}
                        if isinstance(parsed_body, dict):
                            body = parsed_body
                        filename = str(body.get("filename") or body.get("name") or "")
                        language = str(body.get("language") or "")
                        b64 = body.get("audio_base64") or body.get("audio_b64") or body.get("audio")
                        if isinstance(b64, str) and b64.strip():
                            try:
                                audio = decode_audio_b64(b64)
                            except Exception:
                                send_json(self, 400, {"ok": False, "error": "invalid base64 audio", "code": "bad-audio"})
                                return
                            if len(audio) > stt_limit:
                                send_json(self, 413, {"ok": False, "error": f"audio exceeds {stt_limit} bytes", "code": "too-large"})
                                return
                    else:
                        audio = raw
                        filename = self.headers.get("X-Audio-Filename", "")
                        language = self.headers.get("X-Language", "")
                        if audio and len(audio) > stt_limit:
                            send_json(self, 413, {"ok": False, "error": f"audio exceeds {stt_limit} bytes", "code": "too-large"})
                            return
                else:
                    body = self._json_body()

                message = str(body.get("message") or body.get("prompt") or body.get("text") or "").strip()
                agent = str(body.get("agent") or "jarvis").strip().lower()

                # Deterministic persistent-memory commands (local, instant, guarded).
                remember_text = str(body.get("remember") or "").strip()
                if not remember_text and message.lower().startswith("remember "):
                    remember_text = message[len("remember "):].strip()
                if remember_text:
                    ok_m, entry_m, err_m = memory_add(remember_text[:48], remember_text,
                                                      tier="long", pin=True)
                    if not ok_m:
                        send_json(self, 400, {"ok": False, "error": err_m})
                        return
                    reply_m = "Noted, sir — I'll remember that."
                    with CHAT_LOCK:
                        CHAT_HISTORY.append({"role": "user", "content": remember_text, "agent": agent, "at": time.time(), "source": "text"})
                        CHAT_HISTORY.append({"role": "assistant", "content": reply_m, "agent": agent, "at": time.time(), "source": "local-memory"})
                        del CHAT_HISTORY[:-100]
                    send_json(self, 200, {"ok": True, "agent": agent, "reply": reply_m,
                                          "source": "local-memory", "memory": entry_m})
                    return
                low_msg = message.lower()
                if low_msg in ("recall", "what do you remember", "list memories") or low_msg.startswith("recall "):
                    with STORE_LOCK:
                        entries_m = _load_store(MEMORY_FILE, "entries")
                    entries_m = sorted(entries_m,
                        key=lambda e: (bool(e.get("pinned")), int(e.get("uses", 0))), reverse=True)
                    if entries_m:
                        lines = [f"- [{e.get('tier', 'working')}/{e.get('category', 'note')}] "
                                 f"{e.get('key', '')}: {str(e.get('value', ''))[:220]}"
                                 for e in entries_m[:10]]
                        reply_m = f"Memory bank, sir ({len(entries_m)} entries):\n" + "\n".join(lines)
                    else:
                        reply_m = "No stored memories yet, sir. Say 'remember …' to note something."
                    with CHAT_LOCK:
                        CHAT_HISTORY.append({"role": "user", "content": message, "agent": agent, "at": time.time(), "source": "text"})
                        CHAT_HISTORY.append({"role": "assistant", "content": reply_m, "agent": agent, "at": time.time(), "source": "local-memory"})
                        del CHAT_HISTORY[:-100]
                    send_json(self, 200, {"ok": True, "agent": agent, "reply": reply_m, "source": "local-memory"})
                    return
                if agent not in CONFIG.get("agents", {}):
                    agent = "jarvis"
                transcript = ""
                input_source = "text"
                stt_meta = None
                if not message and is_voice_turn and audio:
                    set_orb_state("working", "Transcribing audio with Hex", source="voice")
                    ok_stt, res = transcribe_audio(audio, filename=filename, language=language)
                    if not ok_stt:
                        code = res.get("code")
                        status = {
                            "too-large": 413, "empty-audio": 400, "stt-unavailable": 503,
                            "model-missing": 503, "timeout": 504,
                        }.get(code, 502)
                        set_orb_state("idle", "Transcription failed", source="voice")
                        send_json(self, status, res)
                        return
                    transcript = str(res.get("text") or "").strip()
                    if res.get("no_speech") or not transcript:
                        set_orb_state("idle", "No speech detected", source="voice")
                        send_json(self, 200, {
                            "ok": True, "no_speech": True, "code": "no-speech", "provider": "hex",
                            "transcript": "", "audio_retained": False,
                            "note": "no speech was detected in the audio",
                        })
                        return
                    message = transcript
                    input_source = "audio"
                    stt_meta = {
                        "provider": res.get("provider"), "model": res.get("model"),
                        "latency_ms": res.get("latency_ms"), "language": res.get("language"),
                    }
                if not message:
                    send_json(self, 400, {"ok": False, "error": "message is required"})
                    return

                # Fast-path intents: instant deterministic local replies, no LLM call.
                fast_reply = fast_path_reply(message)
                if fast_reply is not None:
                    with CHAT_LOCK:
                        CHAT_HISTORY.append({"role": "user", "content": message, "agent": agent, "at": time.time(), "source": "text"})
                        CHAT_HISTORY.append({"role": "assistant", "content": fast_reply, "agent": agent, "at": time.time(), "source": "local-fastpath"})
                        del CHAT_HISTORY[:-100]
                    send_json(self, 200, {"ok": True, "agent": agent, "reply": fast_reply,
                                          "source": "local-fastpath", "latency_ms": 0})
                    return

                mode = str(body.get("mode") or "chat").strip().lower()
                hint = register_hint(agent, mode)
                if hint:
                    message = hint + message
                if mode in MODE_HINTS and mode != "tactical":
                    message = f"[{mode.upper()} MODE · {MODE_HINTS[mode]}]\n{message}"
                set_orb_state("working", f"{agent} is processing the request", source="chat")
                svc = probe_services()
                gw_state = (svc.get("omniroute") or {}).get("state")
                gw_timeout = None
                if gw_state != "ok":
                    # Try briefly so recovery is detected quickly, but don't hang
                    # the HUD for the full gateway timeout while OmniRoute is down.
                    gw_timeout = 3.0
                ok, reply, err, meta = call_gateway(message, agent, timeout=gw_timeout)
                extra = {}
                if input_source == "audio":
                    extra = {"transcript": transcript, "input_source": "audio", "stt": stt_meta}
                if ok:
                    set_orb_state("idle", "Response ready", source="chat")
                    resp = {"ok": True, "agent": agent, "reply": reply, "model": meta.get("model"), "latency_ms": meta.get("latency_ms"), "source": "omniroute", **extra}
                else:
                    set_orb_state("waiting", "Gateway unreachable — waiting for OmniRoute", source="chat")
                    resp = {"ok": False, "degraded": True, "agent": agent, "reply": offline_reply(agent, message, err), "error": err, "source": "local-hud", **extra}
                with CHAT_LOCK:
                    CHAT_HISTORY.append({"role": "user", "content": message, "agent": agent, "at": time.time(), "source": input_source})
                    CHAT_HISTORY.append({"role": "assistant", "content": resp["reply"], "agent": agent, "at": time.time(), "source": resp["source"]})
                    del CHAT_HISTORY[:-100]
                send_json(self, 200, resp)
                return

            if path == "/api/stop":
                body = self._json_body()
                rid = str(body.get("run_id", "")).strip()
                with RUN_LOCK:
                    targets = [rid] if rid and rid in ACTIVE_RUNS else list(ACTIVE_RUNS.keys())
                    for k in targets:
                        ACTIVE_RUNS[k].set()
                return send_json(self, 200, {"ok": True, "stopped": len(targets), "run_ids": targets})

            if path == "/api/chat/stream":
                body = self._json_body()
                message = str(body.get("message") or body.get("prompt") or body.get("text") or "").strip()
                agent = str(body.get("agent") or "jarvis").strip().lower()
                if agent not in CONFIG.get("agents", {}):
                    agent = "jarvis"
                mode = str(body.get("mode") or "chat").strip().lower()
                fast_reply = fast_path_reply(message) if mode == "chat" else None
                if fast_reply is None:
                    hint = register_hint(agent, mode)
                    if hint:
                        message = hint + message
                    if mode in MODE_HINTS and mode != "tactical":
                        message = f"[{mode.upper()} MODE · {MODE_HINTS[mode]}]\n{message}"
                if not message:
                    return send_json(self, 400, {"ok": False, "error": "message is required"})
                run_id = f"{int(time.time() * 1000)}-{os.getpid()}"
                cancel = threading.Event()
                with RUN_LOCK:
                    ACTIVE_RUNS[run_id] = cancel
                set_orb_state("working", f"{agent} streaming response", source="stream")
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream; charset=utf-8")
                self.send_header("Cache-Control", "no-cache")
                self.send_header("Connection", "close")
                self.send_header("Access-Control-Allow-Origin", "*")
                self.end_headers()
                try:
                    send_sse(self, "meta", {"run_id": run_id, "agent": agent, "mode": mode})
                    collected = []
                    if fast_reply is not None:
                        send_sse(self, "delta", fast_reply)
                        set_orb_state("idle", "Response ready", source="local-fastpath")
                        send_sse(self, "done", {"run_id": run_id, "ok": True,
                                                "source": "local-fastpath", "reply": fast_reply})
                        with CHAT_LOCK:
                            CHAT_HISTORY.append({"role": "user", "content": message, "agent": agent,
                                                 "at": time.time(), "source": "text"})
                            CHAT_HISTORY.append({"role": "assistant", "content": fast_reply, "agent": agent,
                                                 "at": time.time(), "source": "local-fastpath"})
                            del CHAT_HISTORY[:-100]
                        with RUN_LOCK:
                            ACTIVE_RUNS.pop(run_id, None)
                        return
                    def on_delta(chunk: str):
                        collected.append(chunk)
                        try:
                            send_sse(self, "delta", chunk)
                        except Exception:
                            cancel.set()
                    svc = probe_services()
                    gw_timeout = 3.0 if (svc.get("omniroute") or {}).get("state") != "ok" else None
                    ok, reply, err = call_gateway_stream(message, agent, cancel, on_delta, timeout=gw_timeout)
                    source = "omniroute" if ok else "local-hud"
                    if cancel.is_set():
                        set_orb_state("idle", "Response stopped by user", source="stream")
                        send_sse(self, "stopped", {"run_id": run_id, "partial": "".join(collected)})
                    else:
                        if ok:
                            set_orb_state("idle", "Response ready", source="stream")
                        else:
                            set_orb_state("waiting", "Gateway unreachable — waiting for OmniRoute", source="stream")
                        send_sse(self, "done", {"run_id": run_id, "ok": ok, "source": source,
                                                "reply": reply, "error": err})
                    with CHAT_LOCK:
                        CHAT_HISTORY.append({"role": "user", "content": message, "agent": agent, "at": time.time(), "source": "text"})
                        CHAT_HISTORY.append({"role": "assistant", "content": reply, "agent": agent, "at": time.time(), "source": source})
                        del CHAT_HISTORY[:-100]
                except (BrokenPipeError, ConnectionResetError):
                    cancel.set()
                finally:
                    with RUN_LOCK:
                        ACTIVE_RUNS.pop(run_id, None)
                return

            if path == "/api/index/rebuild":
                send_json(self, 200, mcu_core.build_index(ROOT, force=True))
                return

            if path == "/api/desk/tasks":
                body = self._json_body()
                text = str(body.get("text", "")).strip()[:240]
                if not text:
                    return send_json(self, 400, {"ok": False, "error": "task text is required"})
                with STORE_LOCK:
                    items = _load_store(DESK_FILE, "tasks")[-99:]
                    entry = {"id": f"t-{int(time.time()*1000)}", "text": text,
                             "done": False, "due": str(body.get("due", ""))[:60], "at": now_iso()}
                    items.append(entry)
                    _save_store(DESK_FILE, "tasks", items)
                audit_log("desk-task-add", "T1_reversible", text, "saved")
                return send_json(self, 200, {"ok": True, "task": entry})
            if path == "/api/desk/tasks/toggle":
                body = self._json_body()
                tid = str(body.get("id", ""))
                with STORE_LOCK:
                    items = _load_store(DESK_FILE, "tasks")
                found = False
                for t in items:
                    if t.get("id") == tid:
                        t["done"] = not bool(t.get("done"))
                        found = True
                        break
                if found:
                    with STORE_LOCK:
                        _save_store(DESK_FILE, "tasks", items)
                return send_json(self, 200 if found else 404, {"ok": found})
            if path == "/api/desk/notes":
                body = self._json_body()
                text = str(body.get("text", "")).strip()[:2000]
                if not text:
                    return send_json(self, 400, {"ok": False, "error": "note text is required"})
                with STORE_LOCK:
                    items = _load_store(DESK_FILE, "notes")[-99:]
                    entry = {"id": f"n-{int(time.time()*1000)}", "text": text, "at": now_iso()}
                    items.append(entry)
                    _save_store(DESK_FILE, "notes", items)
                audit_log("desk-note-add", "T1_reversible", text[:80], "saved")
                return send_json(self, 200, {"ok": True, "note": entry})

            if path == "/api/approvals":
                body = self._json_body()
                action = str(body.get("action", "")).strip()[:80]
                tier = str(body.get("tier", "T2")).strip()[:12]
                if not action:
                    return send_json(self, 400, {"ok": False, "error": "action is required"})
                entry = approval_create(action, tier, str(body.get("detail", "")))
                return send_json(self, 200, {"ok": True, "approval": entry})

            if path == "/api/approvals/respond":
                body = self._json_body()
                code, resp = approval_respond(str(body.get("id", "")), str(body.get("decision", "")).strip().lower())
                return send_json(self, code, resp)

            if path == "/api/undo":
                entry = undo_pop()
                if entry is None:
                    return send_json(self, 404, {"ok": False, "error": "undo stack empty"})
                kind = entry.get("kind")
                restored = False
                try:
                    if kind == "file-restore":
                        backup = entry.get("backup")
                        target = ROOT / str(entry.get("path", ""))
                        if backup and Path(backup).is_file() and _allowed_rel(str(entry.get("path", ""))):
                            shutil.copy2(backup, target)
                            restored = True
                            build_index(ROOT, force=True)
                    elif kind == "memory-restore":
                        e = entry.get("entry")
                        if isinstance(e, dict):
                            with STORE_LOCK:
                                items = _load_store(MEMORY_FILE, "entries")
                                items = [x for x in items if x.get("key") != e.get("key")]
                                items.append(e)
                                _save_store(MEMORY_FILE, "entries", items[-200:])
                            restored = True
                    elif kind == "skill-restore":
                        e = entry.get("entry")
                        if isinstance(e, dict):
                            with STORE_LOCK:
                                items = _load_store(SKILLS_FILE, "skills")
                                items = [x for x in items if str(x.get("name", "")).lower() != str(e.get("name", "")).lower()]
                                items.append(e)
                                _save_store(SKILLS_FILE, "skills", items[-50:])
                            restored = True
                except Exception as exc:
                    return send_json(self, 500, {"ok": False, "error": f"undo failed: {exc}"})
                audit_log("undo", "T1_reversible", f"{kind}: {entry.get('path') or entry.get('entry', {}).get('key') or entry.get('entry', {}).get('name')}",
                          "restored" if restored else "no-op")
                return send_json(self, 200, {"ok": restored, "undone": kind})

            if path == "/api/draft":
                body = self._json_body()
                ts = time.strftime("%Y%m%dT%H%M%SZ", time.gmtime())
                backup = STATE_DIR / "backups" / ("mcu-draft-" + ts)
                def _draft_done(path_str: str, backup_str: str):
                    if backup_str:
                        undo_push({"kind": "file-restore", "path": path_str, "backup": backup_str})
                    audit_log("draft-apply", "T2_modify", path_str, "applied")

                code, resp = mcu_core.draft_preview(
                    ROOT, str(body.get("path", "")), str(body.get("instruction", "")),
                    confirm=bool(body.get("confirm", False)), backup_dir=backup,
                    on_applied=_draft_done,
                )
                send_json(self, code, resp)
                return

            if path == "/api/memory/use":
                body = self._json_body()
                key = str(body.get("key", "")).strip()
                with STORE_LOCK:
                    entries = _load_store(MEMORY_FILE, "entries")
                found = False
                for e in entries:
                    if e.get("key") == key:
                        e["uses"] = int(e.get("uses", 0)) + 1
                        e["last_used_at"] = now_iso()
                        found = True
                        break
                if found:
                    with STORE_LOCK:
                        _save_store(MEMORY_FILE, "entries", entries)
                send_json(self, 200 if found else 404, {"ok": found})
                return

            if path == "/api/memory":
                body = self._json_body()
                ok, entry, err = memory_add(
                    str(body.get("key", "")), str(body.get("value", "")),
                    tier=str(body.get("tier", "working")),
                    pin=bool(body.get("pin", False)),
                    category=str(body.get("category", "")),
                )
                if not ok:
                    send_json(self, 400, {"ok": False, "error": err})
                    return
                audit_log("memory-add", "T1_reversible", entry.get("key", ""), "saved")
                send_json(self, 200, {"ok": True, "entry": entry})
                return

            if path == "/api/skills":
                body = self._json_body()
                ok, skill, err = skills_add(str(body.get("name", "")), str(body.get("prompt", "")))
                if not ok:
                    send_json(self, 400, {"ok": False, "error": err})
                    return
                audit_log("skill-forge", "T1_reversible", skill.get("name", ""), "saved")
                send_json(self, 200, {"ok": True, "skill": skill})
                return

            if path == "/api/skills/evolve":
                body = self._json_body()
                code, resp = skills_evolve(
                    str(body.get("name", "")),
                    str(body.get("instruction", "")),
                    bool(body.get("confirm", False)),
                    body.get("k", 2),
                )
                if code == 200 and resp.get("applied"):
                    audit_log("skill-evolve", "T2_modify", str(body.get("name", "")),
                              "applied via " + str(resp.get("engine", "review")))
                send_json(self, code, resp)
                return

            if path == "/api/skills/distill":
                body = self._json_body() if self.command == "POST" else {}
                code, resp = skills_distill(
                    str(body.get("name", "")),
                    body.get("min_uses", 2),
                )
                audit_log("skill-distill-draft", "T0_observe",
                          str(resp.get("suggested_name", "none")), "review only · no write")
                send_json(self, code, resp)
                return

            if path == "/api/skills/run":
                body = self._json_body()
                name = str(body.get("name", "")).strip()
                agent = str(body.get("agent") or "jarvis").strip().lower()
                if agent not in CONFIG.get("agents", {}):
                    agent = "jarvis"
                with STORE_LOCK:
                    entries = _load_store(SKILLS_FILE, "skills")
                skill = next((s for s in entries if str(s.get("name", "")).lower() == name.lower()), None)
                if skill is None:
                    send_json(self, 404, {"ok": False, "error": "unknown skill"})
                    return
                prompt = str(skill.get("prompt", ""))
                with STORE_LOCK:
                    entries = _load_store(SKILLS_FILE, "skills")
                    for s in entries:
                        if s is skill or str(s.get("name", "")).lower() == name.lower():
                            s["runs"] = int(s.get("runs", 0)) + 1
                            skill = s
                            break
                    _save_store(SKILLS_FILE, "skills", entries)
                set_orb_state("working", f"Running skill {name}", source="skill")
                svc = probe_services()
                gw_timeout = 3.0 if (svc.get("omniroute") or {}).get("state") != "ok" else None
                ok, reply, err, meta = call_gateway(prompt, agent, timeout=gw_timeout)
                if ok:
                    set_orb_state("idle", f"Skill {name} complete", source="skill")
                    resp = {"ok": True, "skill": name, "reply": reply, "runs": skill.get("runs", 0),
                            "source": "omniroute", "latency_ms": meta.get("latency_ms")}
                else:
                    set_orb_state("waiting", "Gateway unreachable — waiting for OmniRoute", source="skill")
                    resp = {"ok": False, "degraded": True, "skill": name, "runs": skill.get("runs", 0),
                            "reply": offline_reply(agent, prompt, err), "error": err, "source": "local-hud"}
                with CHAT_LOCK:
                    CHAT_HISTORY.append({"role": "user", "content": prompt, "agent": agent, "at": time.time(), "source": "skill"})
                    CHAT_HISTORY.append({"role": "assistant", "content": resp["reply"], "agent": agent, "at": time.time(), "source": resp["source"]})
                    del CHAT_HISTORY[:-100]
                send_json(self, 200, resp)
                return

            if path == "/api/selfheal/run":
                svc = probe_services(force=True)
                issues = [s for s in svc.values() if s.get("state") not in ("ok", "auth-required")]
                payload = {"ok": True, "time": now_iso(), "healthy": len(svc) - len(issues), "issues": issues, "services": svc}
                _SELFHEAL_LAST.clear()
                _SELFHEAL_LAST.update(payload)
                send_json(self, 200, payload)
                return

            send_json(self, 404, {"ok": False, "error": "not found", "path": path})
        except BrokenPipeError:
            pass
        except Exception as e:
            try:
                send_json(self, 500, {"ok": False, "error": f"{type(e).__name__}: {str(e)[:200]}"})
            except Exception:
                pass


def main():
    ap = argparse.ArgumentParser(description="Iron JARVIS unified server")
    ap.add_argument("--host", default=CONFIG.get("host", "127.0.0.1"))
    ap.add_argument("--port", type=int, default=int(CONFIG.get("port", 8099)))
    args = ap.parse_args()
    _load_orb_state()
    httpd = ThreadingHTTPServer((args.host, args.port), Handler)
    httpd.daemon_threads = True
    print(f"{SERVER_NAME} v{SERVER_VERSION} listening on http://{args.host}:{args.port} at {now_iso()}", flush=True)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("shutting down", flush=True)
    finally:
        httpd.server_close()


if __name__ == "__main__":
    main()
