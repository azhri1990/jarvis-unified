#!/usr/bin/env bash
# Idempotent installer for the Iron JARVIS unified stack.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

chmod +x server.py scripts/doctor.py bin/iron-jarvis scripts/install.sh 2>/dev/null || true
mkdir -p state logs docs ui

# 1. Thinking Orbs (canonical component package)
if [ ! -f "ui/node_modules/@yogesharc/thinking-orbs/package.json" ]; then
  echo "Installing @yogesharc/thinking-orbs…"
  (cd ui && npm install @yogesharc/thinking-orbs@0.1.2 --no-audit --no-fund)
fi

# 2. Launcher on PATH (symlink, single source of truth)
if [ -d /usr/local/bin ] && [ -w /usr/local/bin ]; then
  ln -sfn "$ROOT/bin/iron-jarvis" /usr/local/bin/iron-jarvis
  echo "launcher: /usr/local/bin/iron-jarvis -> $ROOT/bin/iron-jarvis"
else
  echo "warn: /usr/local/bin not writable; add $ROOT/bin to PATH" >&2
fi

# 2b. Hex local STT writer wrapper (binary + model live under runtime/hex)
if [ -x "$ROOT/runtime/hex/current/hex" ] && [ -d /usr/local/bin ] && [ -w /usr/local/bin ]; then
  cat > /usr/local/bin/hex <<EOF
#!/usr/bin/env bash
# Hex CLI wrapper: pins Hex's data/config inside the Iron JARVIS stack so it
# does not collide with the larpcode XDG directories in this environment.
set -euo pipefail
HEX_STACK_ROOT="$ROOT/runtime/hex"
export HEX_APPLICATION_SUPPORT_DIR="\$HEX_STACK_ROOT"
export XDG_CONFIG_HOME="\$HEX_STACK_ROOT/config"
exec "\$HEX_STACK_ROOT/current/hex" "\$@"
EOF
  chmod 755 /usr/local/bin/hex
  echo "hex wrapper: /usr/local/bin/hex -> $ROOT/runtime/hex/current/hex"
fi

# 2c. Bridge config dedupe: OpenCode bridge symlinks point at canonical larpcode configs
CANON_BRIDGE="/root/.antigem_bridge/larpcode"
OPENCODE_BRIDGE="/root/.antigem_bridge/opencode"
if [ -d "$OPENCODE_BRIDGE" ]; then
  for src in "$CANON_BRIDGE"/*; do
    [ -f "$src" ] || continue
    name=$(basename "$src")
    dst="$OPENCODE_BRIDGE/$name"
    if [ ! -e "$dst" ] || [ ! "$dst" -ef "$src" ]; then
      if [ -e "$dst" ] && [ ! -L "$dst" ]; then
        backup_dir="$ROOT/state/backups/bridge-$(date -u +%Y%m%dT%H%M%SZ)"
        mkdir -p "$backup_dir"
        cp -a "$dst" "$backup_dir/$name"
        echo "bridge: backed up $dst -> $backup_dir/$name"
      fi
      ln -sfn "$src" "$dst"
      echo "bridge: linked $dst -> $src"
    fi
  done
else
  echo "warn: bridge dir not found; skipping bridge dedupe" >&2
fi

# 2d. Android Skydive adapter launcher (read-only by default)
ln -sfn "$ROOT/scripts/skydive_android.py" /usr/local/bin/ij-skydive

# 3. Agent profiles (canonical files live in agents/, configs are symlinks)
"$ROOT/bin/iron-jarvis" install-profiles

# 4. Start / restart server
"$ROOT/bin/iron-jarvis" restart

# 5. Diagnose
"$ROOT/bin/iron-jarvis" doctor
echo
echo "HUD: http://127.0.0.1:8099/"
