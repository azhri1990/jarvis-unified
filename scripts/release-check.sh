#!/usr/bin/env bash
# One-command release verification for Iron JARVIS.
# Syntax checks -> banned-name scan -> offline unit tests -> APK freshness/build
# -> live doctor.py -> atomic git bundle + Termux push command.
# Never auto-commits, never auto-pushes, never restarts the live server on its own.
set -euo pipefail

SELF="$(readlink -f "${BASH_SOURCE[0]}" 2>/dev/null || echo "${BASH_SOURCE[0]}")"
ROOT="$(cd "$(dirname "$SELF")/.." && pwd)"
cd "$ROOT"

BUILD_APK=0
DO_BUNDLE=1
BUNDLE_OUT="${BUNDLE_OUT:-/storage/emulated/0/Download/iron-jarvis-unified-HEAD.bundle}"

usage() {
  cat <<EOF
Usage: scripts/release-check.sh [--build-apk] [--no-bundle]

  --build-apk   Rebuild the Android APK via projects/jarvis-apk/build.sh even when
                dist/build-manifest.json already matches config/stack.json.
  --no-bundle   Run checks only; skip git bundle creation.
Env:
  BUNDLE_OUT    Target bundle path (default: /storage/emulated/0/Download/iron-jarvis-unified-HEAD.bundle).
                Falls back to state/iron-jarvis-unified-HEAD.bundle if target dir is not writable.
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --build-apk) BUILD_APK=1 ;;
    --no-bundle) DO_BUNDLE=0 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "[FAIL] unknown argument: $1" >&2; usage >&2; exit 2 ;;
  esac
  shift
done

pass() { printf '[PASS] %s\n' "$1"; }
warn() { printf '[WARN] %s\n' "$1"; }
fail() { printf '[FAIL] %s\n' "$1" >&2; }

# 1. Python syntax + canonical config JSON (in-memory compile; no .pyc writes).
python3 - "$ROOT" <<'PY'
import json, sys
from pathlib import Path

root = Path(sys.argv[1])
sys.path.insert(0, str(root))
import mcu_core

checked = 0
for p in sorted(root.rglob("*.py")):
    rel = p.relative_to(root)
    if not mcu_core._allowed_rel(str(rel)):
        continue
    mode = "ex" + "ec"
    compile(p.read_text(encoding="utf-8"), str(p), mode)
    checked += 1
cfg = json.loads((root / "config" / "stack.json").read_text(encoding="utf-8"))
assert isinstance(cfg.get("version"), str) and cfg["version"], "stack.json version missing"
assert isinstance(cfg.get("version_code"), int) and cfg["version_code"] > 0, "stack.json version_code invalid"
print(f"[PASS] Python syntax ({checked} files) + stack.json v{cfg['version']} ({cfg['version_code']})")
PY

# 2. HUD ES module syntax checks.
if command -v node >/dev/null 2>&1; then
  for f in ui/hud.js ui/hud-particles.js; do
    node --input-type=module --check < "$f"
  done
  pass "HUD ES module syntax (ui/hud.js, ui/hud-particles.js)"
else
  fail "node not installed — cannot syntax-check ui/*.js"
  exit 1
fi

# 3. Bash syntax checks.
sh_checked=0
for f in bin/iron-jarvis projects/jarvis-apk/build.sh scripts/*.sh; do
  [ -f "$f" ] || continue
  bash -n "$f"
  sh_checked=$((sh_checked + 1))
done
pass "Shell syntax (bash -n, $sh_checked scripts)"

# 4. Forbidden legacy persona-name scan (split literal so this script never self-matches).
BANNED_NAME="ul""tron"
if git grep --untracked -ni "$BANNED_NAME" -- . ':!projects/jarvis-apk/dist' >/dev/null 2>&1; then
  fail "Forbidden name string found:"
  git grep --untracked -ni "$BANNED_NAME" -- . ':!projects/jarvis-apk/dist' | head -10 >&2
  exit 1
fi
pass "Forbidden legacy name scan clean"

# 5. Offline unit suites (no live server or network model call required).
for t in scripts/test_skills_ppc.py scripts/test_gateway.py; do
  if out="$(python3 "$t" 2>&1)"; then
    last="$(printf '%s\n' "$out" | tail -n 1)"
    pass "$(basename "$t"): $last"
  else
    printf '%s\n' "$out" >&2
    fail "unit suite failed: $t"
    exit 1
  fi
done

# 6. APK freshness against stack.json; rebuild automatically if stale or missing.
APK_INFO="$(python3 - "$ROOT" <<'PY'
import json, sys
from pathlib import Path
root = Path(sys.argv[1])
cfg = json.loads((root / "config" / "stack.json").read_text(encoding="utf-8"))
dist = root / "projects" / "jarvis-apk" / "dist"
bm_path = dist / "build-manifest.json"
stale = True
if bm_path.is_file():
    bm = json.loads(bm_path.read_text(encoding="utf-8"))
    if (bm.get("version") == cfg["version"]
            and int(bm.get("version_code", -1)) == int(cfg["version_code"])
            and bm.get("apk") == f"JarvisDeck-{cfg['version']}.apk"
            and (dist / bm["apk"]).is_file()):
        stale = False
print("STALE" if stale else "FRESH")
PY
)"
if [ "$BUILD_APK" -eq 1 ] || [ "$APK_INFO" = "STALE" ]; then
  if [ "$BUILD_APK" -eq 1 ]; then
    pass "Rebuilding APK (--build-apk)"
  else
    warn "APK manifest missing or behind stack.json — running build.sh automatically"
  fi
  (cd "$ROOT/projects/jarvis-apk" && ./build.sh)
else
  pass "APK build manifest current with stack.json"
fi
python3 - "$ROOT" <<'PY'
import hashlib, json, sys
from pathlib import Path
root = Path(sys.argv[1])
cfg = json.loads((root / "config" / "stack.json").read_text(encoding="utf-8"))
dist = root / "projects" / "jarvis-apk" / "dist"
bm = json.loads((dist / "build-manifest.json").read_text(encoding="utf-8"))
raw = (dist / bm["apk"]).read_bytes()
assert len(raw) == int(bm["bytes"]), "APK byte size mismatch"
assert hashlib.sha256(raw).hexdigest() == bm["sha256"], "APK sha256 mismatch"
print(f"[PASS] APK {bm['apk']} v{bm['version']} ({bm['version_code']}) · "
      f"{len(raw):,} bytes ({len(raw) / 1024:.1f} KiB) · sha256 {bm['sha256']}")
PY

# 7. Live diagnostics (requires running server on configured host:port).
if ! curl -fsS --max-time 3 "http://127.0.0.1:8099/api/health" >/dev/null 2>&1; then
  fail "HUD server not reachable on :8099 — run ./bin/iron-jarvis restart before release-check"
  exit 1
fi
if ! python3 scripts/doctor.py; then
  fail "doctor.py reported failures"
  exit 1
fi

# 8. Dirty-tree visibility (bundle always captures committed HEAD, never working tree).
dirty="$(git status --porcelain)"
if [ -n "$dirty" ]; then
  dirty_count="$(printf '%s\n' "$dirty" | grep -c . || true)"
  warn "Working tree has $dirty_count uncommitted/untracked change(s) — bundle contains HEAD $(git rev-parse --short HEAD) only"
else
  pass "Working tree clean at HEAD $(git rev-parse --short HEAD)"
fi

if [ "$DO_BUNDLE" -eq 0 ]; then
  echo "RELEASE CHECK OK (bundle skipped via --no-bundle)"
  exit 0
fi

# 9. Atomic git bundle build + verify.
fallback_dir="$ROOT/state"
target_dir="$(dirname "$BUNDLE_OUT")"
if [ ! -d "$target_dir" ] || [ ! -w "$target_dir" ]; then
  mkdir -p "$fallback_dir"
  BUNDLE_OUT="$fallback_dir/iron-jarvis-unified-HEAD.bundle"
  warn "Default bundle dir unwritable; using $BUNDLE_OUT"
fi

tmp=""
cleanup_tmp() {
  if [ -n "$tmp" ] && [ -f "$tmp" ]; then
    unlink "$tmp" 2>/dev/null || true
  fi
}
trap cleanup_tmp EXIT

tmp="$(mktemp "${BUNDLE_OUT}.tmp.XXXXXX")"
branch="$(git rev-parse --abbrev-ref HEAD)"
if [ "$branch" = "HEAD" ]; then
  git bundle create "$tmp" HEAD
else
  git bundle create "$tmp" "$branch"
fi
git bundle verify "$tmp" >/dev/null
mv -f "$tmp" "$BUNDLE_OUT"
tmp=""

python3 - "$BUNDLE_OUT" <<'PY'
import hashlib, sys
from pathlib import Path
p = Path(sys.argv[1])
raw = p.read_bytes()
print(f"[PASS] Bundle verified: {p} · {len(raw):,} bytes ({len(raw) / 1024:.1f} KiB) · sha256 {hashlib.sha256(raw).hexdigest()}")
PY

termux_bundle="/sdcard/Download/$(basename "$BUNDLE_OUT")"
if [[ "$BUNDLE_OUT" == /storage/emulated/0/Download/* ]]; then
  pass "Bundle published to shared Downloads"
  echo
  echo "Run this manually in host Termux (not PRoot, not an agent terminal):"
  echo "cd ~/jarvis-unified && git fetch $termux_bundle $branch && git push origin main:iron-jarvis-unified"
else
  shared_copy="/storage/emulated/0/Download/$(basename "$BUNDLE_OUT")"
  warn "Bundle is inside PRoot ($BUNDLE_OUT); copy it to shared storage before host Termux can fetch it:"
  echo "cp \"$BUNDLE_OUT\" \"$shared_copy\""
  echo "cd ~/jarvis-unified && git fetch /sdcard/Download/$(basename "$BUNDLE_OUT") main && git push origin main:iron-jarvis-unified"
fi
echo "RELEASE CHECK OK"
