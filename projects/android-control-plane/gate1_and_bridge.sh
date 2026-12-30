#!/data/data/com.termux/files/usr/bin/bash
# Gate 1 lean audit + Gate 5 bridge start. Run from Termux only.
set -u

echo "=== Gate 1: lean routing / MCP / plugin audit ==="
python3 - <<'PY'
import json, os, re, shutil, time
home = os.path.expanduser("~")
backup = os.path.join(home, ".config", "opencode", "gate1-backup-" + time.strftime("%Y%m%dT%H%M%SZ"))
os.makedirs(backup, exist_ok=True)

disable_mcp = {
    "upstar", "godot", "gitlab", "deepwiki", "chrome-devtools",
    "gitdiagram", "zword", "playwright", "coderabbit", "fetch",
    "pdfctx", "adb-mcp", "fdb", "docsy", "agent-deck",
}
# auq is intentionally NOT disabled; audit says verify usage first.
disable_plugin_substrings = ("zenox", "opencode-flowgraph", "opencode-auto-resume")

def strip_jsonc(s):
    out = []
    i, n = 0, len(s)
    in_str, esc = False, False
    while i < n:
        c = s[i]
        if in_str:
            out.append(c)
            if esc:
                esc = False
            elif c == "\\":
                esc = True
            elif c == '"':
                in_str = False
            i += 1
            continue
        if c == '"':
            in_str = True
            out.append(c)
            i += 1
            continue
        if c == "/" and i + 1 < n and s[i + 1] == "/":
            while i < n and s[i] != "\n":
                i += 1
            continue
        if c == "/" and i + 1 < n and s[i + 1] == "*":
            i += 2
            while i + 1 < n and not (s[i] == "*" and s[i + 1] == "/"):
                i += 1
            i += 2
            continue
        out.append(c)
        i += 1
    t = "".join(out)
    out, i, n, in_str, esc = [], 0, len(t), False, False
    while i < n:
        c = t[i]
        if in_str:
            out.append(c)
            if esc:
                esc = False
            elif c == "\\":
                esc = True
            elif c == '"':
                in_str = False
            i += 1
            continue
        if c == '"':
            in_str = True
            out.append(c)
            i += 1
            continue
        if c == ",":
            j = i + 1
            while j < n and t[j] in " \t\r\n":
                j += 1
            if j < n and t[j] in "}]":
                i += 1
                continue
        out.append(c)
        i += 1
    return "".join(out)

for directory in (os.path.join(home, ".config", "opencode"), os.path.join(home, ".opencode")):
    if not os.path.isdir(directory):
        continue
    for name in ("opencode.json", "opencode.jsonc"):
        p = os.path.join(directory, name)
        if not os.path.isfile(p):
            continue
        raw = open(p, encoding="utf-8", errors="replace").read()
        shutil.copy2(p, os.path.join(backup, os.path.basename(directory) + "_" + name))
        try:
            obj = json.loads(strip_jsonc(raw))
        except Exception as e:
            print("SKIP unparseable config:", p, type(e).__name__)
            continue
        changed = False
        servers = obj.get("mcp", {}).get("servers", {}) if isinstance(obj, dict) else {}
        if isinstance(servers, dict):
            for srv in disable_mcp:
                entry = servers.get(srv)
                if isinstance(entry, dict) and entry.get("enabled") is not False:
                    entry["enabled"] = False
                    changed = True
        if isinstance(obj, dict):
            key = "plugin" if "plugin" in obj else ("plugins" if "plugins" in obj else None)
            if key and isinstance(obj[key], list):
                kept = []
                for item in obj[key]:
                    label = item if isinstance(item, str) else str(item.get("name", item.get("id", "")) if isinstance(item, dict) else "")
                    if any(sub in label for sub in disable_plugin_substrings):
                        changed = True
                        continue
                    kept.append(item)
                obj[key] = kept
        if changed:
            with open(p, "w", encoding="utf-8") as f:
                json.dump(obj, f, indent=2)
            print("APPLIED:", p)
        else:
            print("UNCHANGED:", p)
print("BACKUP:", backup)
print("allow_fallback and combos/routing left untouched (keyless lanes preserved).")
PY

echo
echo "=== Gate 5: bridge start ==="
cd "$HOME/projects/android-control-plane" || exit 1
env -u LD_PRELOAD bash ./start_bridge.sh
echo
echo "=== bridge health ==="
curl -sf --max-time 5 http://127.0.0.1:8788/bridge/health || echo "bridge health unavailable"
