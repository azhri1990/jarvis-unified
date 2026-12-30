# Iron JARVIS — Termux runtime environment (source from ~/.bashrc)
# Canonical gateway: OmniRoute on 127.0.0.1:20128. Do not store secrets here.
export OMNIROUTE_URL="${OMNIROUTE_URL:-http://127.0.0.1:20128}"
export IRON_JARVIS_URL="${IRON_JARVIS_URL:-http://127.0.0.1:8099}"
export PATH="/workspace/iron-jarvis/bin:$HOME/bin:$PATH"

# Only reference a key if the user already provides it via env/file; never embed one.
if [ -z "${OMNIROUTE_API_KEY:-}" ] && [ -f /public/.omniroute-opencode.key ]; then
  export OMNIROUTE_API_KEY="$(cat /public/.omniroute-opencode.key)"
fi

jarvis-status() { curl -s --max-time 3 "$IRON_JARVIS_URL/api/health" | python3 -m json.tool; }
jarvis-wake()   { curl -s --max-time 3 -X POST "$IRON_JARVIS_URL/api/voice/wake" -H 'Content-Type: application/json' -d '{}'; echo; }
jarvis-start()  { iron-jarvis start; }
jarvis-stop()   { iron-jarvis stop; }
