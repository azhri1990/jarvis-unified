# Public API Research — Clean-Room Adoptions

Sources reviewed 2026-12-31 (READMEs only, no credentials or jailbreak material):
- `mnfst/awesome-free-llm-apis` — permanent free-tier text inference APIs.
- `TonnyL/Awesome_APIs` — catalogue of public developer APIs.

## Adopted into the single canonical stack

| Finding | Adoption | Owner |
| --- | --- | --- |
| Kilo Code free gateway (`https://api.kilo.ai/api/gateway`, no key, 200 req/hr/IP) | Added `kilo-gateway` provider connection inside OmniRoute; `config/stack.json` `gateway.default_model = kg/kilo-auto/free`, `fallback_model = aihorde/koboldcpp/Llama-3.2-3B-Instruct` | OmniRoute `:20128` (single gateway) |
| Keyless fallback providers | `aihorde` retained as second active connection; browser-dependent `duckduckgo-web` / `cloudflare-playground` removed (require unavailable Playwright Chromium) | OmniRoute `:20128` |
| Model fallback pattern | `call_gateway()` and `call_gateway_stream()` retry once on an **independent** `fallback_model` (never `auto/best-coding`, which aliases the Kilo pool) before honest offline reply; bounded by `timeout_seconds` (12 s) and `total_timeout_seconds` (26 s) deadline budget; streaming never retries after partial tokens have been emitted; empty/`None` completions count as failure | `server.py` |
| Hacker News public Firebase API (`hacker-news.firebaseio.com/v0`, keyless) | `hn_brief()` + fast-path intents `tech news` / `hacker news` / `hn` / `news briefing`, 10-min cache, 3 concurrent item fetches (`ThreadPoolExecutor`, 2.5 s list / 2.0 s item timeouts), stale-cache fallback on upstream failure | `server.py` `fast_path_reply()` |
| Free-tier quota visibility (Kilo 200 req/hr/IP) | Rolling 1-hour in-memory counters (`_GW_CALLS`, `_GW_FALLBACKS`) exposed as `gateway_quota` in `/api/health` and on the HUD OmniRoute service row | `server.py` `gateway_quota_payload()`, `ui/hud.js` |
| Open-Meteo Air Quality (keyless) | `aqi_payload()` merged into `/api/weather` | `server.py` |

Measured effect: live `/api/chat` latency dropped from ~12–17 s (`aihorde`) to
**0.9–2.4 s** (`kilo-auto/free`), streaming verified, `doctor.py` `Result: OK`.

## Deliberately not adopted

- Providers requiring payment-card checks, phone/SMS verification, real-name identity,
  OAuth sign-ins, or stored API keys — no new credentials in this stack.
- Browser-scraping free tiers (Playwright/Chromium challenge solving) — heavy, fragile.
- Any second model router or local LLM server — OmniRoute remains the single gateway.
- Jailbreak / guardrail-bypass prompt repositories — rejected on principle.
