#!/usr/bin/env python3
"""Diagnostics for the Iron JARVIS install."""
from __future__ import annotations

import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.parse
import urllib.request
import urllib.error
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def check(ok: bool, label: str, detail: str = "") -> bool:
    mark = "PASS" if ok else "FAIL"
    print(f"[{mark}] {label}" + (f" — {detail}" if detail else ""))
    return ok


WARNINGS = 0


def warn(label: str, detail: str = "") -> None:
    global WARNINGS
    WARNINGS += 1
    print(f"[WARN] {label}" + (f" — {detail}" if detail else ""))


def http_json(url: str, timeout: float = 3.0):
    with urllib.request.urlopen(url, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8", "replace"))


def main() -> int:
    cfg = json.loads((ROOT / "config" / "stack.json").read_text())
    base = f"http://{cfg.get('host', '127.0.0.1')}:{cfg.get('port', 8099)}"
    ok = True

    ok &= check(sys.version_info >= (3, 9), "python3 available", sys.version.split()[0])
    ok &= check((ROOT / "server.py").is_file(), "server.py present")
    ok &= check((ROOT / "ui" / "index.html").is_file(), "HUD index.html present")
    pkg = ROOT / "ui" / "node_modules" / "@yogesharc" / "thinking-orbs" / "package.json"
    if pkg.is_file():
        ver = json.loads(pkg.read_text()).get("version")
        ok &= check(True, "Thinking Orbs package installed", f"@yogesharc/thinking-orbs@{ver}")
    else:
        ok &= check(False, "Thinking Orbs package installed", "run npm install in ui/")
    for agent in ("jarvis", "tactical"):
        ok &= check((ROOT / "agents" / f"{agent}.md").is_file(), f"agent profile present: {agent}")
    launcher = Path("/usr/local/bin/iron-jarvis")
    rc_script = ROOT / "scripts" / "release-check.sh"
    ok &= check(rc_script.is_file() and os.access(str(rc_script), os.X_OK),
                "release-check.sh present and executable")
    if launcher.exists() or launcher.is_symlink():
        try:
            target = os.path.realpath(str(launcher))
            ok &= check(target == str((ROOT / "bin" / "iron-jarvis").resolve()), "iron-jarvis launcher linked", target)
        except OSError:
            warn("iron-jarvis launcher unreadable")
    else:
        warn("iron-jarvis launcher not installed", "run scripts/install.sh")

    for cfgdir in ("/root/.config/opencode/agents", "/root/.larpcode/xdg/config/opencode/agents"):
        for agent in ("jarvis", "tactical"):
            p = Path(cfgdir) / f"{agent}.md"
            if p.is_symlink():
                print(f"[PASS] profile linked: {p} -> {os.path.realpath(str(p))}")
            elif p.exists():
                warn(f"profile exists but is not a symlink: {p}")
            else:
                warn(f"profile not linked: {p}")

    try:
        health = http_json(base + "/api/health?force=1", timeout=6)
        ok &= check(health.get("ok") is True, "server /api/health", f"v{health.get('version')} uptime {health.get('uptime_s')}s")
        services = health.get("services") or {}
        for name, s in services.items():
            state = s.get("state")
            if state in ("ok", "auth-required"):
                print(f"[PASS] service {name}: {state}" + (f" (HTTP {s.get('status_code')}, {s.get('latency_ms')}ms)" if s.get("status_code") else ""))
            else:
                warn(f"service {name}: {state}", s.get("error") or s.get("url", ""))
        ok &= check(bool(services), "service probe returned data", f"{len(services)} services")
        gq = health.get("gateway_quota") or {}
        ok &= check(isinstance(gq.get("used_last_hour"), int) and gq.get("hourly_limit", 0) > 0,
                    "gateway_quota meter exposed",
                    f"Kilo {gq.get('used_last_hour')}/{gq.get('hourly_limit')} · fb {gq.get('fallback_attempts_last_hour')}")
    except Exception as e:
        ok &= check(False, "server /api/health", f"{type(e).__name__}: {e}")

    try:
        docs = urllib.request.urlopen(base + "/api/docs?name=README", timeout=3).read()
        ok &= check(len(docs) > 100, "docs endpoint", f"{len(docs)} bytes")
    except Exception as e:
        warn("docs endpoint", str(e))
    try:
        orb = urllib.request.urlopen(base + "/ui/vendor/orb-core.js", timeout=3).read()
        ok &= check(b"mountOrb" in orb, "Thinking Orbs vanilla bundle served", f"{len(orb)} bytes")
    except Exception as e:
        ok &= check(False, "Thinking Orbs bundle served", str(e))
    dist_dir = ROOT / "projects" / "jarvis-apk" / "dist"
    try:
        bm = json.loads((dist_dir / "build-manifest.json").read_text(encoding="utf-8"))
        exp_name = f"JarvisDeck-{cfg.get('version')}.apk"
        ver_ok = (bm.get("version") == cfg.get("version")
                  and int(bm.get("version_code", -1)) == int(cfg.get("version_code", -2))
                  and bm.get("apk") == exp_name)
        ok &= check(ver_ok, "APK build manifest matches stack.json",
                    f"stack {cfg.get('version')} ({cfg.get('version_code')}) vs manifest {bm.get('version')} ({bm.get('version_code')})")
        apks = sorted(p.name for p in dist_dir.glob("JarvisDeck-*.apk"))
        ok &= check(apks == [exp_name], "Single canonical APK in dist/", ", ".join(apks) or "none")
        raw = (dist_dir / str(bm["apk"])).read_bytes()
        sz = len(raw)
        digest = hashlib.sha256(raw).hexdigest()
        ok &= check(sz == int(bm.get("bytes", -1)) and digest == bm.get("sha256"),
                    "APK exact bytes + sha256",
                    f"{sz:,} bytes ({sz / 1024:.1f} KiB) · sha256 {digest[:12]}…")
        aapt2 = Path(os.environ.get("ANDROID_SDK_ROOT", "/root/Android/Sdk")) / "build-tools" / "36.0.0" / "aapt2"
        if aapt2.is_file():
            p = subprocess.run([str(aapt2), "dump", "badging", str(dist_dir / bm["apk"])],
                               capture_output=True, text=True, timeout=15)
            line = next((ln for ln in p.stdout.splitlines() if ln.startswith("package: ")), "")
            badging_ok = (f"versionCode='{cfg.get('version_code')}'" in line
                          and f"versionName='{cfg.get('version')}'" in line)
            ok &= check(badging_ok, "APK aapt2 badging version", line[:140])
    except Exception as e:
        ok &= check(False, "APK manifest/integrity check", f"{type(e).__name__}: {e}")
    ref_html = urllib.request.urlopen(base + "/", timeout=3).read().decode("utf-8", "replace")
    hud_js = urllib.request.urlopen(base + "/ui/hud.js?v=2.0.0", timeout=3).read().decode("utf-8", "replace")
    particles_js = urllib.request.urlopen(base + "/ui/hud-particles.js", timeout=3).read().decode("utf-8", "replace")
    anim_css = urllib.request.urlopen(base + "/ui/hud.css?v=2.0.0", timeout=3).read().decode("utf-8", "replace")
    ok &= check("mcu-greeting" in ref_html and "mcu-bars" in ref_html and "N = 900" in particles_js
                and "mcu-pill-pulse" in anim_css and "mcu-degraded" in ref_html
                and "FIX CONNECTION" in ref_html,
                "MCU reference HUD + plasma animations", "greeting, metric bars, 900-particle filaments, recovery banner")
    recover = Path("/storage/emulated/0/Download/termux-config/jarvis_recover.sh")
    ok &= check(recover.is_file() and "Unified core boot check" in recover.read_text(encoding="utf-8", errors="replace"),
                "Termux recovery boot check", "HUD/OmniRoute/bridge status")
    try:
        mem = json.loads(urllib.request.urlopen(base + "/api/memory", timeout=3).read())
        skl = json.loads(urllib.request.urlopen(base + "/api/skills", timeout=3).read())
        ok &= check(mem.get("ok") is True and skl.get("ok") is True,
                    "memory & skill forge endpoints", f"{mem.get('count', 0)} memories, {skl.get('count', 0)} skills")
    except Exception as e:
        ok &= check(False, "memory & skill forge endpoints", str(e))
    try:
        probe = urllib.request.Request(base + "/api/memory",
            data=json.dumps({"key": "secret-probe", "value": "sk-" + "A" * 24}).encode(),
            headers={"Content-Type": "application/json"}, method="POST")
        try:
            urllib.request.urlopen(probe, timeout=3).read()
            guarded = False
        except urllib.error.HTTPError as he:
            guarded = he.code == 400
        ok &= check(guarded, "memory secret guardrail", "rejects token/credential-shaped values")
    except Exception as e:
        ok &= check(False, "memory secret guardrail", str(e))
    try:
        pol = json.loads(urllib.request.urlopen(base + "/api/policy", timeout=3).read())
        safe = (pol.get("code_execution") is False and pol.get("clipboard_read") is False
                and pol.get("camera_access") is False and pol.get("secret_guardrail") is True)
        ok &= check(safe, "safety policy endpoint", "no code execution, no camera/clipboard, guardrails on")
    except Exception as e:
        ok &= check(False, "safety policy endpoint", str(e))
    try:
        brief = json.loads(urllib.request.urlopen(base + "/api/briefing", timeout=4).read())
        tiers = brief.get("context", {}).get("orb", {}).get("state")
        ok &= check(brief.get("ok") is True and isinstance(brief.get("suggestions"), list),
                    "deterministic briefing endpoint", f"orb={tiers}, {len(brief.get('suggestions', []))} suggestions")
    except Exception as e:
        ok &= check(False, "deterministic briefing endpoint", str(e))
    try:
        idx = json.loads(urllib.request.urlopen(base + "/api/index?q=OmniRoute&limit=3", timeout=4).read())
        cyber = json.loads(urllib.request.urlopen(base + "/api/cyber/scan", timeout=4).read())
        smap = json.loads(urllib.request.urlopen(base + "/api/stack/map", timeout=4).read())
        owners = set((smap.get("canonical_owners") or {}).keys())
        ok &= check(idx.get("ok") is True and idx.get("engine") == "rrf-5" and len(idx.get("hits", [])) > 0,
                    "V3Code-inspired RRF-5 hybrid index", f"{idx.get('files', 0)} files indexed, 5 signals")
        smap = json.loads(urllib.request.urlopen(base + "/api/stack/map", timeout=3).read())
        policy = smap.get("policy", {})
        ok &= check("J.A.R.V.I.S." in str(smap.get("identity", "")) and "UNIFIED CORE" in str(smap.get("identity", ""))
                    and policy.get("unified_core") is True and bool(policy.get("tactical_role")),
                    "J.A.R.V.I.S. UNIFIED CORE (tactical register intact)", str(smap.get("identity", "")))
        ctx = json.loads(urllib.request.urlopen(base + "/api/context?q=call_gateway_stream", timeout=4).read())
        ok &= check(len(ctx.get("context_bridge", [])) > 0,
                    "V3Code-inspired Context Bridge", f"{len(ctx.get('context_bridge', []))} real signatures")
        findings = cyber.get("findings") or []
        ok &= check(cyber.get("clean") is True and not findings, "cyber protection scan",
                    f"{cyber.get('scanned_files', 0)} files, {len(findings)} findings"
                    + (f" — {findings[0].get('path')}:{findings[0].get('line')} {findings[0].get('rule')}" if findings else ""))
        ok &= check({"V3Code-inspired", "iCode", "Termux", "APK", "Hex STT"}.issubset(owners),
                    "canonical stack owner map", ", ".join(sorted(owners)))
        hud_html = urllib.request.urlopen(base + "/", timeout=3).read().decode("utf-8", "replace")
        ok &= check("mcu-reactor-frame" in hud_html and "mcu-theme" in hud_html
                    and "mcu-particles" in hud_html and "mcu-dock" in hud_html,
                    "MCU particle HUD skin", "particle orb + theme toggle + mic dock")
        hud_js = urllib.request.urlopen(base + "/ui/hud.js", timeout=3).read().decode("utf-8", "replace")
        ok &= check(all(s in hud_html for s in ('id="dev-msg-tile"', 'id="dev-notif-tile"',
                                               'id="dev-notif-note"', 'data-mcu="skills"',
                                               'id="mcu-drawer-custom"'))
                    and "openSkillsDrawer" in hud_js and "openNotificationAccessSettings" in hud_js
                    and 'fetch("/api/skills"' in hud_js,
                    "HUD notification-access tiles + guarded Skills distill review UI")
        hud_css = urllib.request.urlopen(base + "/ui/hud.css?v=2.1.0", timeout=3).read().decode("utf-8", "replace")
        themes = ["mk7", "mklv", "crimson", "emerald", "arctic", "violet"]
        ok &= check(all(f'data-mcu-theme="{t}"' in hud_css for t in themes)
                    and "mcu-powersave" in hud_css and "mcu-boot" in hud_css,
                    "6-theme HUD + power-save + cinematic boot", ", ".join(themes))
        wx = json.loads(urllib.request.urlopen(base + "/api/weather", timeout=6).read())
        ok &= check("provider" in wx and "location" in wx, "Desk weather endpoint",
                    f"{wx.get('temperature_c', 'offline')}°C · {wx.get('condition', wx.get('error', '—'))}")
        fast = json.loads(urllib.request.urlopen(urllib.request.Request(
            base + "/api/chat", data=b'{"message":"time"}',
            headers={"Content-Type": "application/json"}, method="POST"), timeout=3).read())
        ok &= check(fast.get("source") == "local-fastpath", "fast-path intent engine", "instant local replies")
        h2doc = urllib.request.urlopen(base + "/api/docs?name=harness2", timeout=3).read().decode("utf-8", "replace")
        ok &= check("Propose–Probe–Compose" in h2doc and "T2 approval" in h2doc,
                    "Harness² Propose–Probe–Compose skill evolution",
                    "guarded prompt-template revisions · no code execution")
        distill = json.loads(urllib.request.urlopen(urllib.request.Request(
            base + "/api/skills/distill", data=b'{"min_uses":2}',
            headers={"Content-Type": "application/json"}, method="POST"), timeout=3).read())
        ok &= check(distill.get("ok") is True and distill.get("applied") is False,
                    "Guarded collective distillation (review-only)", "no auto-create / auto-apply")
        audit = json.loads(urllib.request.urlopen(base + "/api/audit?limit=5", timeout=3).read())
        appr = json.loads(urllib.request.urlopen(base + "/api/approvals", timeout=3).read())
        desk = json.loads(urllib.request.urlopen(base + "/api/desk", timeout=3).read())
        ok &= check(audit.get("ok") is True and appr.get("ok") is True and desk.get("ok") is True,
                    "audit / approvals / desk endpoints",
                    f"{audit.get('count', 0)} audit, {appr.get('count', 0)} pending, {len(desk.get('tasks', []))} tasks")
    except Exception as e:
        ok &= check(False, "V3Code/MCU core checks", str(e))
    try:
        req = urllib.request.Request(base + "/api/chat/stream", data=b'{"message":"time"}',
            headers={"Content-Type": "application/json"}, method="POST")
        with urllib.request.urlopen(req, timeout=6) as r:
            stream = r.read().decode("utf-8", "replace")
        ok &= check("event: meta" in stream and ("event: done" in stream or "event: stopped" in stream),
                    "streaming chat + STOP registry", "SSE meta/delta/done")
    except Exception as e:
        ok &= check(False, "streaming chat + STOP registry", str(e))

    for script, label in (("test_skills_ppc.py", "Skill PPC/distillation unit tests"),
                          ("test_gateway.py", "Gateway/quota/HN unit tests")):
        try:
            p = subprocess.run([sys.executable, str(ROOT / "scripts" / script)],
                               capture_output=True, text=True, timeout=45)
            last = (p.stdout.strip().splitlines() or [p.stderr.strip()[-160:] or "failed"])[-1]
            ok &= check(p.returncode == 0, label, last)
        except Exception as e:
            ok &= check(False, label, str(e))

    # Local STT (Hex) ------------------------------------------------------
    stt = cfg.get("stt", {})
    hex_bin = Path(stt.get("binary", "/usr/local/bin/hex"))
    hex_ok = hex_bin.is_file() and os.access(hex_bin, os.X_OK)
    if hex_ok:
        try:
            proc = subprocess.run([str(hex_bin), "--version"], capture_output=True, text=True, timeout=8)
            out = (proc.stdout or proc.stderr or "").strip()
            ok &= check(proc.returncode == 0 and out.startswith("hex "), "Hex CLI present", out or f"exit {proc.returncode}")
        except Exception as e:
            ok &= check(False, "Hex CLI present", f"{type(e).__name__}: {e}")
    else:
        ok &= check(False, "Hex CLI present", f"missing or not executable: {hex_bin}")
    model_file = Path(stt.get("model_file", ""))
    if model_file.is_file():
        ok &= check(True, "Hex STT model installed",
                    f"{model_file.name} ({model_file.stat().st_size:,} bytes / {model_file.stat().st_size / (1024 * 1024):.1f} MiB)")
    else:
        ok &= check(False, "Hex STT model installed", f"missing: {model_file}")
    if hex_ok and model_file.is_file():
        try:
            proc = subprocess.run([str(hex_bin), "model", "status"], capture_output=True, text=True, timeout=20)
            lines = [ln for ln in (proc.stdout or "").strip().splitlines() if ln.strip()]
            line = lines[-1] if lines else ""
            parts = line.split("\t")
            verified = len(parts) >= 2 and parts[0] == "installed" and parts[1] == "verified"
            ok &= check(verified, "Hex model checksum-verified", line[:120])
        except Exception as e:
            ok &= check(False, "Hex model checksum-verified", f"{type(e).__name__}: {e}")
    try:
        stt_api = http_json(base + "/api/stt", timeout=4)
        ready = bool(stt_api.get("ok") and stt_api.get("ready"))
        detail = f"{stt_api.get('provider')} {stt_api.get('version') or ''} · {stt_api.get('model')} · {stt_api.get('state')}".strip()
        ok &= check(ready, "STT endpoint ready", detail)
    except Exception as e:
        ok &= check(False, "STT endpoint ready", f"{type(e).__name__}: {e}")

    # Wiring and dedupe drift checks -------------------------------------
    ignore = ROOT / ".gitignore"
    if ignore.is_file():
        ig = ignore.read_text(encoding="utf-8", errors="replace")
        ok &= check(all(x in ig for x in ("state/", "logs/", "runtime/hex/", "ui/node_modules/")),
                    ".gitignore protects private state and runtime")
    else:
        warn(".gitignore missing", "state/backups may be committed")

    changelog = ROOT / "docs" / "CHANGELOG.md"
    if changelog.is_symlink() and os.path.realpath(str(changelog)) == str((ROOT / "CHANGELOG.md").resolve()):
        print(f"[PASS] changelog deduplicated: docs/CHANGELOG.md -> {os.readlink(str(changelog))}")
    else:
        warn("docs/CHANGELOG.md is not linked to ../CHANGELOG.md", "duplicate changelog")

    termux_env = ROOT / "runtime" / "termux" / "env.sh"
    ok &= check(termux_env.is_file(), "Termux env helper present")

    canon_bridge = Path("/root/.antigem_bridge/larpcode")
    opencode_bridge = Path("/root/.antigem_bridge/opencode")
    bridge_ok = True
    for src in sorted(p for p in canon_bridge.iterdir() if p.is_file()):
        dst = opencode_bridge / src.name
        if not dst.is_symlink() or os.path.realpath(str(dst)) != os.path.realpath(str(src)):
            warn(f"bridge config not deduplicated: {dst}")
            bridge_ok = False
    for name in ("opencode.json", "mcp_servers.json"):
        src = canon_bridge / name
        dst = opencode_bridge / name
        if not src.is_file():
            warn(f"canonical bridge config missing: {src}")
            bridge_ok = False
            continue
        if not dst.is_symlink() or os.path.realpath(str(dst)) != os.path.realpath(str(src)):
            warn(f"bridge config not deduplicated: {dst}")
            bridge_ok = False
            continue
        try:
            text = src.read_text(encoding="utf-8")
            doc = json.loads(text)
            entries = doc.get("mcp", {}).get("servers", doc) if isinstance(doc, dict) else {}
            icode = entries.get("icode", {}) if isinstance(entries, dict) else {}
            hexmcp = entries.get("hex", {}) if isinstance(entries, dict) else {}
            icode_url = str(icode.get("url") or "")
            good = (
                icode_url.startswith("http://127.0.0.1:")
                and icode_url.endswith("/mcp")
                and hexmcp.get("type") == "local"
                and hexmcp.get("command") == ["/usr/local/bin/hex", "mcp"]
                and "46159" not in text
            )
            if not good:
                warn(f"bridge config endpoints drifted: {src}", "expected loopback icode /mcp + local hex MCP")
                bridge_ok = False
        except Exception as e:
            warn(f"bridge config unreadable: {src}", type(e).__name__)
            bridge_ok = False
    ok &= check(bridge_ok, "OpenCode/larpcode bridge configs deduplicated", "shared canonical bridge files")

    # Android Skydive adapter --------------------------------------------
    adapter = ROOT / "scripts" / "skydive_android.py"
    launcher = Path("/usr/local/bin/ij-skydive")
    adapter_ok = adapter.is_file() and launcher.is_symlink() and os.path.realpath(str(launcher)) == os.path.realpath(str(adapter))
    ok &= check(adapter_ok, "Android Skydive adapter installed", "iron-jarvis skydive / ij-skydive")
    try:
        sky = http_json(base + "/api/skydive/status", timeout=3)
        ok &= check(sky.get("ok") is True, "Skydive status endpoint", sky.get("mode", ""))
    except Exception as e:
        warn("Skydive status endpoint", f"{type(e).__name__}: {e}")

    # Skill-derived runtime checks (security, voice, packaging, docs) ----
    banned = re.compile(r"(shell\s*=\s*True|\beval\s*\(|\bexec\s*\(|pickle\.load|yaml\.load\s*\()")
    scan_files = [ROOT / "server.py", ROOT / "scripts" / "doctor.py", ROOT / "bin" / "iron-jarvis"]
    hits = []
    for path in scan_files:
        if path.is_file():
            text = path.read_text(encoding="utf-8", errors="replace")
            for lineno, line in enumerate(text.splitlines(), 1):
                if banned.search(line):
                    hits.append(f"{path.relative_to(ROOT)}:{lineno}")
    ok &= check(not hits, "Python security scan clean", "no unsafe shell/eval/exec/load calls" if not hits else ", ".join(hits[:5]))

    try:
        req = urllib.request.Request(base + "/api/fs/list?path=../../etc")
        try:
            urllib.request.urlopen(req, timeout=3)
            traversal_blocked = False
        except urllib.error.HTTPError as e:
            traversal_blocked = e.code in (400, 403)
        ok &= check(traversal_blocked, "filesystem API blocks path traversal")
    except Exception as e:
        warn("filesystem API traversal check", f"{type(e).__name__}: {e}")

    try:
        with urllib.request.urlopen(base + "/", timeout=3) as r:
            html = r.read().decode("utf-8", "replace")
        doc_names = sorted(set(re.findall(r'data-doc="([^"]+)"', html)))
        missing = []
        for name in doc_names:
            try:
                urllib.request.urlopen(base + "/api/docs?name=" + urllib.parse.quote(name), timeout=3).read(64)
            except Exception:
                missing.append(name)
        ok &= check(bool(doc_names) and not missing, "HUD docs buttons resolve", f"{len(doc_names)} buttons" + (f"; missing: {missing}" if missing else ""))
    except Exception as e:
        warn("HUD docs buttons check", f"{type(e).__name__}: {e}")

    try:
        root_ok = urllib.request.urlopen(base + "/", timeout=3).status == 200
        voice_ok = urllib.request.urlopen(base + "/voice.html", timeout=3).status == 200
        try:
            urllib.request.urlopen(base + "/definitely-not-a-page.html", timeout=3)
            unknown_404 = False
        except urllib.error.HTTPError as e:
            unknown_404 = e.code == 404
        ok &= check(root_ok and voice_ok and unknown_404, "HUD SPA packaging routes", "root/voice 200, unknown 404")
    except Exception as e:
        warn("HUD SPA packaging routes", f"{type(e).__name__}: {e}")

    if not ok:
        print("\nResult: FAILURES PRESENT")
        return 1
    if WARNINGS:
        print(f"\nResult: OK (with {WARNINGS} warning{'s' if WARNINGS != 1 else ''})")
    else:
        print("\nResult: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
