#!/usr/bin/env python3
"""Termux bridge: HTTP control (:8788) + WebSocket PTY (:8788/bridge/pty)
+ raw TCP PTY relay (:8790) for Android TerminalView.

Run: python3 bridge.py
"""
import asyncio, json, os, pty, fcntl, termios, struct, subprocess, uuid, time, shlex
from aiohttp import web, WSMsgType

BASE = os.path.dirname(os.path.abspath(__file__))
STATE = os.path.join(BASE, "state")
PTY_LEDGER = os.path.join(STATE, "pty_sessions.json")
JOBS = os.path.join(STATE, "jobs.json")
HTTP_PORT = 8788
TCP_PORT = 8790
MAX_SESSIONS = 8
MAX_PTY = 4
os.makedirs(STATE, exist_ok=True)


def tmux(*args, check=False):
    r = subprocess.run(["tmux", *args], capture_output=True, text=True)
    if check and r.returncode != 0:
        raise RuntimeError(r.stderr.strip() or "tmux failed")
    return r


def tmux_sessions():
    return [s for s in tmux("list-sessions", "-F", "#S").stdout.split("\n") if s]


def ensure_session(name):
    if name not in tmux_sessions():
        tmux("new-session", "-d", "-s", name, "bash")


def run_cmd(cmd, cwd=None, timeout=30, proot=False):
    if proot:
        cmd = f'proot-distro login debian -- /bin/bash -c "cd {cwd or "/root"} && {cmd}"'
    else:
        if cwd:
            cmd = f"cd {cwd} && {cmd}"
    try:
        r = subprocess.run(cmd, shell=True, capture_output=True, text=True, timeout=timeout)
        return {"exit_code": r.returncode, "stdout": r.stdout, "stderr": r.stderr}
    except subprocess.TimeoutExpired:
        return {"exit_code": -1, "stdout": "", "stderr": "timeout"}
    except Exception as e:
        return {"exit_code": -1, "stdout": "", "stderr": str(e)}


def proot_available():
    try:
        return "debian" in subprocess.run(["proot-distro", "list"], capture_output=True, text=True).stdout
    except Exception:
        return False


def _load(path, default):
    try:
        with open(path) as f:
            return json.load(f)
    except Exception:
        return default


def _save(path, obj):
    tmp = path + ".tmp"
    with open(tmp, "w") as f:
        json.dump(obj, f, indent=2)
    os.replace(tmp, path)


def pty_ledger():
    return _load(PTY_LEDGER, {})


def save_pty_ledger(led):
    _save(PTY_LEDGER, led)


def jobs():
    return _load(JOBS, {})


def save_jobs(j):
    _save(JOBS, j)


def job_status(job):
    if tmux("has-session", "-t", job["name"]).returncode != 0:
        job["status"] = "missing"
        return job
    r = tmux("list-panes", "-t", job["name"], "-F", "#{pane_dead} #{pane_dead_status}")
    parts = r.stdout.split()
    if len(parts) == 2:
        job["status"] = "exited" if parts[0] == "1" else "running"
        job["exit_code"] = int(parts[1]) if parts[1].isdigit() else None
    return job


def start_job(body):
    jobs_db = jobs()
    jid = uuid.uuid4().hex[:8]
    name = f"job-{jid}"
    cmd = body.get("command") or body.get("cmd") or ""
    cwd = body.get("cwd") or BASE
    log = os.path.join(STATE, f"job-{jid}.log")
    open(log, "wb").close()
    tmux("new-session", "-d", "-s", name, "-c", cwd, "bash", "-lc", cmd)
    tmux("pipe-pane", "-t", name, f"cat >> {shlex.quote(log)}")
    job = {
        "id": jid,
        "name": name,
        "command": cmd,
        "cwd": cwd,
        "log": log,
        "created": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
        "status": "running",
        "exit_code": None,
    }
    jobs_db[jid] = job_status(job)
    save_jobs(jobs_db)
    return job


def cancel_job(job):
    tmux("kill-session", "-t", job["tmux_session"])
    job["status"] = "cancelled"
    jobs()[job["id"]] = job_status(job)
    save_jobs(jobs())


def set_winsize(fd, rows, cols):
    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))


async def pty_ws(request):
    ws = web.WebSocketResponse(max_msg_size=4 * 1024 * 1024)
    await ws.prepare(request)
    params = request.query
    name = params.get("session", "term")
    cols = int(params.get("cols", 80))
    rows = int(params.get("rows", 24))
    led = pty_ledger()
    if len([k for k, v in led.items() if v.get("attached")]) >= MAX_PTY:
        await ws.close(code=1013, message_text="too many PTYs")
        return ws
    ensure_session(name)
    master, slave = pty.openpty()
    set_winsize(slave, rows, cols)
    pty_env = os.environ.copy()
    pty_env["TERM"] = "screen-256color"
    proc = subprocess.Popen(
        ["tmux", "attach", "-t", name],
        stdin=slave, stdout=slave, stderr=slave,
        env=pty_env,
        start_new_session=True, close_fds=True,
    )
    os.close(slave)
    key = uuid.uuid4().hex[:8]
    led[key] = {"id": key, "session": name, "cols": cols, "rows": rows,
                "pid": proc.pid, "created": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
                "attached": True}
    save_pty_ledger(led)
    loop = asyncio.get_running_loop()

    async def reader():
        while True:
            try:
                data = await loop.run_in_executor(None, os.read, master, 65536)
            except OSError:
                break
            if not data:
                break
            await ws.send_bytes(data)

    async def writer():
        async for msg in ws:
            if msg.type == WSMsgType.BINARY:
                os.write(master, msg.data)
            elif msg.type == WSMsgType.TEXT:
                try:
                    m = json.loads(msg.data)
                except Exception:
                    continue
                if m.get("type") == "resize":
                    c, r = int(m.get("cols", cols)), int(m.get("rows", rows))
                    cols, rows = c, r
                    led[key].update({"cols": c, "rows": r})
                    save_pty_ledger(led)
                    set_winsize(master, r, c)
                elif m.get("type") == "input":
                    os.write(master, m.get("data", "").encode())
                elif m.get("type") == "close":
                    break
            elif msg.type == WSMsgType.ERROR:
                break

    try:
        await asyncio.gather(reader(), writer())
    finally:
        try:
            proc.terminate()
        except Exception:
            pass
        try:
            os.close(master)
        except Exception:
            pass
        led.pop(key, None)
        save_pty_ledger(led)
    return ws


async def tcp_relay(reader, writer):
    name = "term"
    ensure_session(name)
    master, slave = pty.openpty()
    set_winsize(slave, 24, 80)
    pty_env = os.environ.copy()
    pty_env["TERM"] = "screen-256color"
    proc = subprocess.Popen(
        ["tmux", "attach", "-t", name],
        stdin=slave, stdout=slave, stderr=slave,
        env=pty_env,
        start_new_session=True, close_fds=True,
    )
    os.close(slave)
    loop = asyncio.get_running_loop()
    led = pty_ledger()
    key = uuid.uuid4().hex[:8]
    led[key] = {"id": key, "session": name, "transport": "tcp",
                "pid": proc.pid, "created": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
                "attached": True}
    save_pty_ledger(led)

    async def rd():
        while True:
            try:
                data = await loop.run_in_executor(None, os.read, master, 65536)
            except OSError:
                break
            if not data:
                break
            writer.write(data)
            await writer.drain()

    async def wr():
        while True:
            data = await reader.read(65536)
            if not data:
                break
            os.write(master, data)

    try:
        await asyncio.gather(rd(), wr())
    finally:
        try:
            proc.terminate()
        except Exception:
            pass
        try:
            os.close(master)
        except Exception:
            pass
        led.pop(key, None)
        save_pty_ledger(led)
        writer.close()


async def health(request):
    return web.json_response({
        "status": "ok", "termux": True, "proot": proot_available(),
        "sessions": len(tmux_sessions()), "pty": len(pty_ledger()),
        "jobs": len(jobs()),
    })


async def sessions(request):
    return web.json_response([{"name": s, "attached": False} for s in tmux_sessions()])


async def addons(request):
    return web.json_response([])  # manifest dir: see addons/*.addon.json


async def snapshot(request):
    return web.json_response({"note": "stub — wire to git snapshot",
                             "snapshot": os.environ.get("SNAPSHOT", "")})


async def exec_handler(request):
    body = await request.json()
    res = await asyncio.to_thread(run_cmd, body.get("cmd", ""), body.get("cwd"),
                                 int(body.get("timeout_ms", 30000)) // 1000)
    return web.json_response(res)


async def proot_exec_handler(request):
    body = await request.json()
    res = await asyncio.to_thread(run_cmd, body.get("cmd", ""), body.get("cwd"),
                                 int(body.get("timeout_ms", 30000)) // 1000, proot=True)
    return web.json_response(res)


async def rollback_handler(request):
    body = await request.json() if request.content_type == "application/json" else {}
    if not body.get("confirm"):
        return web.json_response({"error": "confirm required", "code": "BAD_REQUEST"}, status=400)
    return web.json_response({"status": "stub", "note": "wire to wrapper cmd_rollback"})


async def create_session(request):
    body = await request.json()
    name = body.get("name", "")
    if name in tmux_sessions():
        return web.json_response({"error": "exists", "code": "CONFLICT"}, status=409)
    if len(tmux_sessions()) >= MAX_SESSIONS:
        return web.json_response({"error": "limit", "code": "RATE_LIMITED"}, status=429)
    tmux("new-session", "-d", "-s", name, body.get("command", "bash"))
    return web.json_response({"name": name, "created": True}, status=201)


async def delete_session(request):
    name = request.path.rsplit("/", 1)[-1]
    if name in tmux_sessions():
        tmux("kill-session", "-t", name)
        return web.json_response({"killed": name})
    return web.json_response({"error": "not found", "code": "NOT_FOUND"}, status=404)


async def list_jobs(request):
    out = {}
    for jid, job in jobs().items():
        out[jid] = job_status(job)
    save_jobs(out)
    return web.json_response(out)


async def create_job(request):
    body = await request.json()
    return web.json_response(start_job(body), status=201)


async def get_job(request):
    jid = request.match_info["id"]
    job = jobs().get(jid)
    if not job:
        return web.json_response({"error": "not found", "code": "NOT_FOUND"}, status=404)
    return web.json_response(job_status(job))


async def cancel_job_handler(request):
    jid = request.match_info["id"]
    job = jobs().get(jid)
    if not job:
        return web.json_response({"error": "not found", "code": "NOT_FOUND"}, status=404)
    cancel_job(job)
    return web.json_response(job)


async def pty_ledger_handler(request):
    return web.json_response(pty_ledger())


async def pty_ws_route(request):
    return await pty_ws(request)


def build_app():
    app = web.Application()
    app.router.add_get("/bridge/health", health)
    app.router.add_get("/bridge/sessions", sessions)
    app.router.add_post("/bridge/sessions", create_session)
    app.router.add_delete("/bridge/sessions/{name}", delete_session)
    app.router.add_post("/bridge/exec", exec_handler)
    app.router.add_post("/bridge/proot/exec", proot_exec_handler)
    app.router.add_post("/bridge/rollback", rollback_handler)
    app.router.add_get("/bridge/addons", addons)
    app.router.add_get("/bridge/snapshot", snapshot)
    app.router.add_get("/bridge/jobs", list_jobs)
    app.router.add_post("/bridge/jobs", create_job)
    app.router.add_get("/bridge/jobs/{id}", get_job)
    app.router.add_post("/bridge/jobs/{id}/cancel", cancel_job_handler)
    app.router.add_get("/bridge/pty/ledger", pty_ledger_handler)
    app.router.add_get("/bridge/pty", pty_ws_route)
    return app


async def main():
    cfg = web.AppRunner(build_app())
    await cfg.setup()
    await web.TCPSite(cfg, "127.0.0.1", HTTP_PORT).start()
    await asyncio.start_server(tcp_relay, "127.0.0.1", TCP_PORT)
    print(f"Termux bridge HTTP+WS on 127.0.0.1:{HTTP_PORT}, TCP PTY relay on {TCP_PORT}")
    await asyncio.Event().wait()


if __name__ == "__main__":
    asyncio.run(main())