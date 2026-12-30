# Remote Execution Contract (Android Control Plane ↔ Termux Host)

## Overview

The Android control plane app never executes code directly. All execution is
delegated to the Termux host via the **wrapper bridge** (`127.0.0.1:8787`) or
a dedicated **Termux bridge service** (`127.0.0.1:8788`, optional).

## Transport

- **Base URL:** `http://127.0.0.1:8787` (wrapper) — always localhost; no remote host.
- **Protocol:** HTTP/1.1 + WebSocket upgrade for PTY streams.
- **Auth:** None (local loopback). The wrapper's `sk_omniroute` placeholder is
  never transmitted; it stays on the host.
- **Content-Type:** `application/json` for control messages; `application/octet-stream`
  for binary payloads (APKs, diffs).

## Endpoints

### Wrapper (existing, `:8787`)

| Method | Path | Description |
|--------|------|-------------|
| GET | `/wrapper/status` | Active profile, egress mode, allow_fallback, last_refusal |
| POST | `/wrapper/profile` | Switch profile: `{"name": "..."}` |
| GET | `/v1/models` | Proxied model list (keyless) |

### Termux Bridge (new, `:8788`, optional)

| Method | Path | Description |
|--------|------|-------------|
| GET | `/bridge/health` | `{"status":"ok","termux":true,"proot":bool}` |
| GET | `/bridge/sessions` | List tmux sessions: `[{"name":"oc-wrap","attached":bool}]` |
| POST | `/bridge/sessions` | Create session: `{"name":"...","command":"..."}` |
| DELETE | `/bridge/sessions/{name}` | Kill session |
| GET | `/bridge/sessions/{name}/output?offset=N` | Poll output (fallback if WS unavailable) |
| WS | `/bridge/sessions/{name}/pty` | Bidirectional PTY stream (stdin/stdout/stderr) |
| POST | `/bridge/exec` | One-shot exec: `{"cmd":"...","cwd":"...","timeout_ms":30000}` → `{"exit_code":int,"stdout":"...","stderr":"..."}` |
| POST | `/bridge/proot/exec` | Exec inside proot-debian: same body/response |
| GET | `/bridge/addons` | List installed add-ons |
| POST | `/bridge/addons/install` | Install add-on from manifest URL or local path |
| POST | `/bridge/addons/{id}/enable` | Enable/disable add-on |
| GET | `/bridge/snapshot` | Current git snapshot info (oid, dirty files) |
| POST | `/bridge/rollback` | Rollback to last snapshot: `{"repo":"...","confirm":true}` |

## WebSocket PTY Protocol

```
Client → Server: {"type":"input","data":"ls\n"}
Client → Server: {"type":"resize","cols":80,"rows":24}
Server → Client: {"type":"output","data":"..."}
Server → Client: {"type":"exit","code":0}
```

- Server sends output as base64-encoded bytes.
- Heartbeat: server sends `{"type":"ping"}` every 15s; client must reply `{"type":"pong"}`.
- On disconnect, the tmux session persists (reattach via new WS).

## Error Responses

All errors return JSON: `{"error":"...","code":"...","detail":"..."}`

| HTTP | Code | Meaning |
|------|------|---------|
| 400 | `BAD_REQUEST` | Malformed body |
| 404 | `NOT_FOUND` | Session/addon not found |
| 409 | `CONFLICT` | Session already exists |
| 429 | `RATE_LIMITED` | Too many concurrent sessions |
| 503 | `HOST_UNAVAILABLE` | Termux bridge not running |

## Security

- Loopback only. No auth (local device). If exposed via port forwarding, add token auth.
- Secrets never transit the bridge; `auth_env` is resolved on the host.
- `allow_fallback` is a host-side setting; the app can request but not override to `true`.
- Rollback requires explicit `confirm: true` (or `--yes` on CLI).
- Add-on install requires user confirmation in the app's diff-approval modal.

## Backward Compatibility

- Wrapper endpoints (`/wrapper/*`, `/v1/*`) are stable and unchanged.
- Bridge endpoints are additive; missing bridge = degraded mode (no PTY, no exec).
- App must handle 503 from bridge gracefully (show "host unavailable" banner).