# proot Fallback Specification

## Purpose

Some tools (Factory Droid, Cursor Agent, Gradle plugins) are glibc-linked
binaries that cannot run natively on Termux (Bionic). The control plane
supports a **proot-debian** fallback for executing these.

## Detection

On bridge startup, detect proot availability:

```bash
proot-distro list 2>/dev/null | grep -q debian && echo "available"
```

If proot-debian is present, set `hostCapabilities: ["proot"]` in
`/bridge/health`.

## Execution Contract

`POST /bridge/proot/exec` accepts the same body as `/bridge/exec`:
```json
{"cmd": "...", "cwd": "...", "timeout_ms": 30000}
```

The bridge wraps the command:
```bash
proot-distro login debian -- /bin/bash -c "cd {cwd} && {cmd}"
```

Response is identical: `{"exit_code": int, "stdout": "...", "stderr": "..."}`.

## Limitations

- proot adds ~2-5s startup overhead per invocation.
- Filesystem paths differ: Termux home is `/data/data/com.termux/files/home`,
  proot home is `/root`. The bridge maps paths automatically.
- Network: proot shares the host network stack (no isolation).
- No GPU/CUDA inside proot on Android.

## Fallback Chain

When an add-on's entrypoint specifies `"type": "proot-binary"`:
1. Try native execution first (if binary is Bionic-compatible).
2. On `ENOENT` / `exec format error`, fall back to proot.
3. If proot is unavailable, return 503 `HOST_UNAVAILABLE` with
   `detail: "proot-debian not installed; install via: pkg install proot-distro && proot-distro install debian"`.

## User-Facing UX

- The app shows a "proot" badge next to add-ons that require it.
- First use of a proot add-on shows a one-time confirmation dialog:
  "This add-on requires proot-debian. Install? (~200MB)"
- If the user declines, the add-on is disabled.