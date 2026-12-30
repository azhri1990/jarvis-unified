# Termux PTY Bridge Specification

## Goal

Expose tmux-backed PTY sessions from the Termux host to the Android app over
WebSocket, enabling interactive terminal use (run commands, view output,
resize) without a separate SSH daemon.

## Architecture

```
Android App (Compose)
    │  WebSocket (ws://127.0.0.1:8788/bridge/pty?session=&cols=&rows=)
    ▼
Termux Bridge Service (Python, port 8788)
    │  subprocess / pty.fork  -> tmux attach -t <name>
    ▼
tmux session (term, oc-wrap, oc-shell, etc.)
    │
    ▼
Termux shell (bash/zsh) or proot-debian
```

## Termux Bridge Service

A lightweight Python service (`bridge.py`) that:

1. Manages tmux sessions (list, create, kill, attach).
2. Forks a PTY per WebSocket client and pipes I/O to/from tmux `attach`.
3. Enforces concurrency limits (max 4 simultaneous PTY connections).
4. Forces `TERM=screen-256color` in the PTY environment (never inherits `TERM=dumb` — see note below).
5. Sends heartbeats and handles clean disconnect.
6. Exposes a raw TCP PTY relay on `:8790` (alternative transport for TerminalView).

### Dependencies
- Python 3.11+ (Termux package)
- `aiohttp` (pip, Termux-compatible)
- tmux (already installed)
- `pty` module (stdlib)

### Startup
```bash
cd ~/projects/android-control-plane
./start_bridge.sh   # or: nohup python3 bridge.py > tmp/opencode/bridge.log 2>&1 &
```

## PTY Lifecycle

1. **Connect:** Client opens WS to `/bridge/pty?session=<name>&cols=<n>&rows=<n>`.
2. **Attach:** Bridge runs `tmux attach -t <name>` in a forked PTY with `TERM=screen-256color`.
3. **Stream:** Bidirectional I/O per WebSocket protocol (binary frames = raw PTY bytes; text frames = JSON control messages `{"type":"resize","cols":N,"rows":M}` or `{"type":"input","data":"..."}` or `{"type":"close"}`).
4. **Resize:** Client sends a `{"type":"resize"}` text frame; bridge calls `TIOCSWINSZ` ioctl on the PTY master.
5. **Disconnect:** PTY persists; tmux session survives. Client can reconnect.
6. **Kill:** Client sends `{"type":"close"}` + closes WS, or DELETE `/bridge/sessions/<name>` to destroy the tmux session.

### Endpoints (actual implementation, :8788)

| Method | Path | Purpose |
|--------|------|---------|
| GET | `/bridge/health` | Health (`status`, `termux`, `proot`, `sessions`, `pty`, `jobs`) |
| GET | `/bridge/sessions` | List tmux sessions |
| POST | `/bridge/sessions` | Create tmux session (`{"name","command"}`) |
| DELETE | `/bridge/sessions/{name}` | Kill a tmux session |
| GET | `/bridge/pty` | WebSocket PTY (`?session=&cols=&rows=`) |
| GET | `/bridge/pty/ledger` | PTY ledger JSON |
| POST | `/bridge/exec` | Run command (`{"cmd","cwd","timeout_ms"}`) |
| POST | `/bridge/proot/exec` | Run command in proot-debian |
| POST | `/bridge/rollback` | Rollback stub |
| GET | `/bridge/addons` | Add-on manifest stub |
| GET | `/bridge/snapshot` | Snapshot stub |
| GET | `/bridge/jobs` | List jobs |
| POST | `/bridge/jobs` | Create job |
| GET | `/bridge/jobs/{id}` | Get job |
| POST | `/bridge/jobs/{id}/cancel` | Cancel job |

### Raw TCP PTY relay (`:8790`)
Alternative to WS: open a raw TCP connection to `127.0.0.1:8790`; bytes flow directly to/from the PTY master. Same `tmux attach` backend, `TERM=screen-256color`. Used as the fallback transport when WebSocket is unavailable.

## Fallback (no WebSocket)

Use the raw TCP relay on `:8790` (preferred over polling) or the polling endpoints:
- `GET /bridge/sessions/{name}/output?offset=N` → stub (not implemented)
- `POST /bridge/sessions/{name}/input` → stub (not implemented)

Polling interval: 500ms. Not suitable for interactive use but works for log viewing.

## Concurrency & Limits

- Max 4 simultaneous PTY WebSocket connections.
- Max 8 tmux sessions total.
- Idle sessions (no WS for 30 min) are auto-killed unless pinned.
- Session names: `^[a-zA-Z0-9_-]+$`, max 32 chars.

## Android Compose Integration

The `ControlPlaneScreen` terminal card should:

- Show "Connect" / "Disconnect" / "Kill" buttons.
- Connect to `ws://127.0.0.1:8788/bridge/pty?session=term&cols=80&rows=24`.
- Render incoming binary frames via `TerminalEmulator.append(byte[], int)` on a `TerminalSession` whose emulator backs the `TerminalView`.
- Send user key input as WebSocket binary/text frames back to the bridge.
- Display connection status (connected/disconnected/reconnecting).
- Offer "Detach" (close WS, keep session) and "Kill" (destroy session).

### TERM note (important)
`tmux attach` fails with `open terminal failed: terminal does not support clear` when `TERM=dumb` is inherited (nohup'd bridge, `infocmp clear` fails on Termux due to terminfo access). `bridge.py` hardcodes `pty_env["TERM"]="screen-256color"` in both `pty_ws` and `tcp_relay`. Do not reintroduce TERM inheritance.

## Testing on Termux

```bash
# Start bridge
./start_bridge.sh
# Health
curl -s http://127.0.0.1:8788/bridge/health
# Sessions
curl -s http://127.0.0.1:8788/bridge/sessions
# PTY ledger
curl -s http://127.0.0.1:8788/bridge/pty/ledger
```
