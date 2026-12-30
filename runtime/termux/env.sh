# Iron JARVIS — Termux runtime environment (source from ~/.bashrc)
# Canonical gateway: OmniRoute on 127.0.0.1:20128. Do not store secrets here.
export OMNIROUTE_URL="${OMNIROUTE_URL:-http://127.0.0.1:20128}"
export IRON_JARVIS_URL="${IRON_JARVIS_URL:-http://127.0.0.1:8099}"
export PATH="/workspace/iron-jarvis/bin:$HOME/bin:$PATH"

# Only reference a key if the user already provides it via env/file; never embed one.
if [ -z "${OMNIROUTE_API_KEY:-}" ] && [ -f /public/.omniroute-opencode.key ]; then
  export OMNIROUTE_API_KEY="$(cat /public/.omniroute-opencode.key)"
fi

jarvis-banner() {
  cat <<'EOF'
   ╭──────────────────────────────────────────────────────────╮
   │  ◉  J.A.R.V.I.S. // MARK VII  ·  STARK INDUSTRIES LOCAL  │
   │      V3CODE MEMORY/INDEX  ·  ICODE MCP  ·  TERMUX HOST    │
   ╰──────────────────────────────────────────────────────────╯
EOF
  echo "  HUD   $IRON_JARVIS_URL        GW $OMNIROUTE_URL"
}
jarvis-boot() {
  echo "  ◉  J.A.R.V.I.S. // ULTRON · UNIFIED CORE BOOT CHECK"
  local hud gw br
  hud="$(curl -s --max-time 3 -o /dev/null -w '%{http_code}' "$IRON_JARVIS_URL/api/version" || true)"
  gw="$(curl -s --max-time 3 -o /dev/null -w '%{http_code}' "$OMNIROUTE_URL/api/health" || true)"
  br="$(curl -s --max-time 3 -o /dev/null -w '%{http_code}' 'http://127.0.0.1:8788/bridge/health' || true)"
  echo "  HUD :8099        ${hud:-000}"
  echo "  OmniRoute :20128 ${gw:-000}"
  echo "  Termux bridge    ${br:-000}"
  echo "  Recovery: bash /sdcard/Download/termux-config/jarvis_recover.sh"
}
jarvis-status() { curl -s --max-time 3 "$IRON_JARVIS_URL/api/health" | python3 -m json.tool; }
jarvis-wake()   { curl -s --max-time 3 -X POST "$IRON_JARVIS_URL/api/voice/wake" -H 'Content-Type: application/json' -d '{}'; echo; }
jarvis-start()  { jarvis-banner; iron-jarvis start; }
jarvis-stop()   { iron-jarvis stop; }
