#!/usr/bin/env python3
"""Offline unit tests for gateway fallback, timeout budgets, streaming safety, and MODE_HINTS.

No network access (urlopen monkeypatched) and no persistent state writes.
"""
import io
import json
import sys
import threading
import time
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
import server  # noqa: E402


class FakeResponse:
    def __init__(self, body: bytes, content_type: str = "application/json"):
        self._body = body
        self.headers = {"Content-Type": content_type}
        self.status = 200

    def read(self, n: int = -1) -> bytes:
        return self._body

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


class FakeSSE:
    """Yields SSE lines, then optionally raises mid-stream."""

    def __init__(self, lines: list[bytes], fail_after: bool = False):
        self._lines = lines
        self._fail_after = fail_after
        self.headers = {"Content-Type": "text/event-stream"}
        self.status = 200

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False

    def __iter__(self):
        for line in self._lines:
            yield line
        if self._fail_after:
            raise TimeoutError("simulated mid-stream drop")


def http_429() -> urllib.error.HTTPError:
    return urllib.error.HTTPError(
        "http://127.0.0.1:20128/v1/chat/completions", 429, "Too Many Requests",
        hdrs=None, fp=io.BytesIO(b'{"error":"rate limited"}'),
    )


def completion_bytes(model: str, content) -> bytes:
    return json.dumps({"model": model, "choices": [{"message": {"role": "assistant", "content": content}}]}).encode()


def test_call_gateway() -> None:
    real_urlopen = server.urllib.request.urlopen
    default_model = server.CONFIG["gateway"]["default_model"]
    fallback_model = server.CONFIG["gateway"]["fallback_model"]
    assert fallback_model != default_model, "fallback must differ from default model"
    assert fallback_model != "auto/best-coding", "fallback must not alias primary provider pool"
    calls: list[tuple[str, float]] = []
    script: list = []

    def fake_urlopen(req, timeout=None):
        body = json.loads(req.data.decode("utf-8"))
        calls.append((body["model"], float(timeout)))
        step = script.pop(0)
        if isinstance(step, Exception):
            raise step
        return step

    server.urllib.request.urlopen = fake_urlopen
    try:
        # 1. Primary succeeds: no fallback call.
        script[:] = [FakeResponse(completion_bytes("kilo-primary", "ONLINE"))]
        ok, reply, err, meta = server.call_gateway("ping", "jarvis")
        assert ok and reply == "ONLINE" and err is None, (ok, reply, err)
        assert len(calls) == 1 and calls[0][0] == default_model, calls
        assert calls[0][1] <= float(server.CONFIG["gateway"]["timeout_seconds"]), calls

        # 2. Primary 429 -> fallback once on independent provider, allow_fallback=False inside.
        calls.clear()
        script[:] = [http_429(), FakeResponse(completion_bytes("aihorde-model", "FALLBACK_OK"))]
        ok, reply, err, meta = server.call_gateway("ping", "jarvis")
        assert ok and reply == "FALLBACK_OK", (ok, reply, err)
        assert [c[0] for c in calls] == [default_model, fallback_model], calls

        # 3. Both fail -> bounded at exactly two attempts, returns ok=False cleanly.
        calls.clear()
        script[:] = [http_429(), TimeoutError("fallback timeout")]
        ok, reply, err, meta = server.call_gateway("ping", "jarvis")
        assert not ok and err and len(calls) == 2, (ok, err, calls)

        # 4. Reasoning-only empty content (None) treated as failure -> fallback.
        calls.clear()
        script[:] = [FakeResponse(completion_bytes("kilo-primary", None)),
                     FakeResponse(completion_bytes("aihorde-model", "REAL_TEXT"))]
        ok, reply, err, meta = server.call_gateway("ping", "jarvis")
        assert ok and reply == "REAL_TEXT" and len(calls) == 2, (ok, reply, calls)

        # 5. Expired total deadline -> no fallback attempt.
        calls.clear()
        script[:] = [http_429()]
        ok, reply, err, meta = server.call_gateway("ping", "jarvis", deadline=time.time() - 1)
        assert not ok and len(calls) == 1, (ok, calls)

        # 6. Timeout budget caps per-attempt timeout to remaining deadline.
        calls.clear()
        script[:] = [FakeResponse(completion_bytes("kilo-primary", "OK"))]
        server.call_gateway("ping", "jarvis", timeout=30, deadline=time.time() + 5)
        assert 1.0 <= calls[0][1] <= 5.5, calls
    finally:
        server.urllib.request.urlopen = real_urlopen


def test_call_gateway_stream() -> None:
    real_urlopen = server.urllib.request.urlopen
    fallback_model = server.CONFIG["gateway"]["fallback_model"]
    calls: list[str] = []
    script: list = []

    def fake_urlopen(req, timeout=None):
        body = json.loads(req.data.decode("utf-8"))
        calls.append(body["model"])
        step = script.pop(0)
        if isinstance(step, Exception):
            raise step
        return step

    server.urllib.request.urlopen = fake_urlopen
    orig_offline = server.offline_reply
    server.offline_reply = lambda agent, msg, err: "Offline fallback line."
    try:
        # 1. Failure before any token -> fallback stream used.
        calls.clear()
        script[:] = [http_429(), FakeSSE([
            b'data: {"choices":[{"delta":{"content":"FALL"}}]}\n\n',
            b'data: {"choices":[{"delta":{"content":"BACK"}}]}\n\n',
            b"data: [DONE]\n\n",
        ])]
        deltas: list[str] = []
        cancel = threading.Event()
        ok, reply, err = server.call_gateway_stream("ping", "jarvis", cancel, deltas.append)
        assert ok and reply == "FALLBACK" and "".join(deltas) == "FALLBACK", (ok, reply, deltas)
        assert calls == [server.CONFIG["gateway"]["default_model"], fallback_model], calls

        # 2. Partial tokens already emitted -> NO provider fallback (prevents duplicated text).
        calls.clear()
        script[:] = [FakeSSE([
            b'data: {"choices":[{"delta":{"content":"PARTIAL"}}]}\n\n',
        ], fail_after=True)]
        deltas.clear()
        ok, reply, err = server.call_gateway_stream("ping", "jarvis", cancel, deltas.append)
        assert len(calls) == 1, f"mid-stream failure must not re-prompt provider: {calls}"
        assert not ok and err and "PARTIAL" in reply and "Offline fallback" in reply, reply

        # 3. Cancellation honoured, no fallback.
        # A cancelled event before request aborts inside stream loop without fallback:
        script[:] = [FakeSSE([b'data: {"choices":[{"delta":{"content":"X"}}]}\n\n'])]
        calls.clear()
        cancel2 = threading.Event()
        cancel2.set()
        ok, reply, err = server.call_gateway_stream("ping", "jarvis", cancel2, lambda c: None)
        assert not ok and err == "stopped" and calls == [server.CONFIG["gateway"]["default_model"]], (ok, err, calls)
    finally:
        server.urllib.request.urlopen = real_urlopen
        server.offline_reply = orig_offline


def test_mode_hints_http() -> None:
    """Exercise real /api/chat and /api/chat/stream handlers for MODE_HINTS regressions."""
    orig_gw = server.call_gateway
    orig_stream = server.call_gateway_stream
    orig_probe = server.probe_services
    orig_set_orb = server.set_orb_state
    orig_audit = server.audit_log
    orig_offline = server.offline_reply
    orig_hist = list(server.CHAT_HISTORY)
    captured: dict[str, str] = {}

    def fake_gw(message, agent, timeout=None, **kw):
        captured["chat"] = message
        return True, "CHAT_OK", None, {"status_code": 200, "model": "mock", "latency_ms": 1}

    def fake_stream(message, agent, cancel, on_delta, timeout=None, **kw):
        captured["stream"] = message
        on_delta("STREAM_OK")
        return True, "STREAM_OK", None

    server.call_gateway = fake_gw
    server.call_gateway_stream = fake_stream
    server.probe_services = lambda force=False, max_age=4.0: {"omniroute": {"state": "ok"}}
    server.set_orb_state = lambda *a, **k: True
    server.audit_log = lambda *a, **k: None
    server.offline_reply = lambda agent, msg, err: "OFFLINE"

    httpd = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
    t = threading.Thread(target=httpd.serve_forever, daemon=True)
    t.start()
    base = f"http://127.0.0.1:{httpd.server_address[1]}"

    def post(path: str, payload: dict) -> str:
        req = urllib.request.Request(base + path, data=json.dumps(payload).encode("utf-8"),
                                     headers={"Content-Type": "application/json"}, method="POST")
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.read().decode("utf-8", "replace")

    try:
        raw_chat = post("/api/chat", {"message": "zzprobe chat debug", "mode": "debug"})
        assert json.loads(raw_chat).get("reply") == "CHAT_OK", raw_chat
        assert server.MODE_HINTS["debug"] in captured.get("chat", ""), captured

        post("/api/chat", {"message": "zzprobe plain chat", "mode": "chat"})
        assert server.MODE_HINTS["debug"] not in captured.get("chat", ""), captured

        sse_plan = post("/api/chat/stream", {"message": "zzprobe stream plan", "mode": "plan"})
        assert "event: done" in sse_plan and "STREAM_OK" in sse_plan, sse_plan
        assert server.MODE_HINTS["plan"] in captured.get("stream", ""), captured

        sse_tac = post("/api/chat/stream", {"message": "zzprobe stream tactical", "mode": "tactical"})
        assert "UnboundLocalError" not in sse_tac, sse_tac
        assert "event: done" in sse_tac, sse_tac
    finally:
        httpd.shutdown()
        httpd.server_close()
        t.join(timeout=5)
        server.call_gateway = orig_gw
        server.call_gateway_stream = orig_stream
        server.probe_services = orig_probe
        server.set_orb_state = orig_set_orb
        server.audit_log = orig_audit
        server.offline_reply = orig_offline
        with server.CHAT_LOCK:
            server.CHAT_HISTORY[:] = orig_hist


def test_quota_and_hn() -> None:
    saved_calls = list(server._GW_CALLS)
    saved_fbs = list(server._GW_FALLBACKS)
    saved_cache = dict(server._HN_CACHE)
    real_urlopen = server.urllib.request.urlopen
    try:
        now = time.time()
        server._GW_CALLS[:] = [now - 3700, now - 10]
        server._GW_FALLBACKS[:] = [now - 3700, now - 20]
        q = server.gateway_quota_payload()
        assert q["used_last_hour"] == 1 and q["fallback_attempts_last_hour"] == 1, q
        assert q["remaining_estimate"] == q["hourly_limit"] - 1, q

        server._record_gateway_attempt("kg/kilo-auto/free", is_fallback=False)
        server._record_gateway_attempt("aihorde/koboldcpp/Llama-3.2-3B-Instruct", is_fallback=True)
        q = server.gateway_quota_payload()
        assert q["used_last_hour"] == 2 and q["fallback_attempts_last_hour"] == 2, q

        # Verify call_gateway records Kilo attempt + fallback attempt end-to-end.
        server._GW_CALLS.clear()
        server._GW_FALLBACKS.clear()
        seq = [http_429(), FakeResponse(completion_bytes("aihorde", "OK"))]

        def fake_gw_urlopen(req, timeout=None):
            step = seq.pop(0)
            if isinstance(step, Exception):
                raise step
            return step

        server.urllib.request.urlopen = fake_gw_urlopen
        ok, _, _, _ = server.call_gateway("ping", "jarvis")
        assert ok, "mocked fallback should succeed"
        q = server.gateway_quota_payload()
        assert q["used_last_hour"] == 1 and q["fallback_attempts_last_hour"] == 1, q

        # HN cache hit: zero network calls.
        server._HN_CACHE.update({"at": time.time(), "titles": ["Cached One", "Cached Two"]})
        hn_calls = []

        def forbidden_urlopen(*a, **k):
            hn_calls.append(1)
            raise AssertionError("network must not be called on fresh cache hit")

        server.urllib.request.urlopen = forbidden_urlopen
        out = server.hn_brief()
        assert out == "Top Hacker News: Cached One · Cached Two" and not hn_calls, out

        # Parallel fetch: 3 items x 0.25s each must finish well under sequential 0.75s.
        server._HN_CACHE.update({"at": 0.0, "titles": []})

        def fake_hn_urlopen(url, timeout=None):
            if url.endswith("topstories.json"):
                assert timeout == 2.5, timeout
                return FakeResponse(b"[101, 102, 103]")
            for i in (101, 102, 103):
                if url.endswith(f"/item/{i}.json"):
                    time.sleep(0.25)
                    return FakeResponse(json.dumps({"title": f"Story {i}"}).encode())
            raise AssertionError(f"unexpected url {url}")

        server.urllib.request.urlopen = fake_hn_urlopen
        t0 = time.time()
        out = server.hn_brief()
        dt = time.time() - t0
        assert out == "Top Hacker News: Story 101 · Story 102 · Story 103", out
        assert dt < 0.65, f"expected concurrent fetch (<0.65s), took {dt:.2f}s"

        # Stale cache served on total upstream failure.
        server._HN_CACHE.update({"at": time.time() - 700, "titles": ["Stale A", "Stale B"]})

        def failing_urlopen(*a, **k):
            raise TimeoutError("hn down")

        server.urllib.request.urlopen = failing_urlopen
        out = server.hn_brief()
        assert out == "Top Hacker News (cached): Stale A · Stale B", out

        # Empty cache + failure -> honest unavailable message.
        server._HN_CACHE.update({"at": 0.0, "titles": []})
        out = server.hn_brief()
        assert out == "Hacker News feed unavailable at the moment, sir.", out
    finally:
        server.urllib.request.urlopen = real_urlopen
        server._GW_CALLS[:] = saved_calls
        server._GW_FALLBACKS[:] = saved_fbs
        server._HN_CACHE.clear()
        server._HN_CACHE.update(saved_cache)


def main() -> int:
    saved_calls = list(server._GW_CALLS)
    saved_fbs = list(server._GW_FALLBACKS)
    try:
        test_call_gateway()
        test_call_gateway_stream()
        test_mode_hints_http()
        test_quota_and_hn()
    finally:
        server._GW_CALLS[:] = saved_calls
        server._GW_FALLBACKS[:] = saved_fbs
    print("PASS: gateway fallback, budgets, stream safety, STOP, MODE_HINTS, quota meter, HN concurrent/stale")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
