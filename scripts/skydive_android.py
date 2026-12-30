#!/usr/bin/env python3
"""Android-capable Skydive adapter for the Iron JARVIS stack.

Reverse-engineered from the portable observe -> plan -> act contract of
Anil-matcha/open-skydive and walidboulanouar/freefall (both MIT), mapped onto
iCode's phone-control MCP tools on 127.0.0.1:33609/mcp. Stdlib only.

Default is dry-run; --execute is required for any mutating phone action.
Credentials are read from the canonical bridge config and never printed.
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.request
from pathlib import Path

BRIDGE = Path("/root/.antigem_bridge/larpcode/mcp_servers.json")
HUD = "http://127.0.0.1:8099"

READ_TOOLS = {
    "phone_screen", "phone_look", "phone_foreground", "phone_packages",
    "phone_settings", "phone_notifications", "phone_capabilities",
}
ACTION_TOOLS = {
    "phone_tap", "phone_type", "phone_fill", "phone_key", "phone_scroll",
    "phone_drag", "phone_pinch", "phone_actions", "phone_launch", "phone_open",
    "phone_open_app", "phone_wait",
}
ALLOWED = READ_TOOLS | ACTION_TOOLS


class McpClient:
    def __init__(self, timeout: float = 12.0):
        cfg = json.loads(BRIDGE.read_text())
        entry = cfg.get("mcp", {}).get("servers", cfg).get("icode", {})
        self.url = entry.get("url", "http://127.0.0.1:33609/mcp")
        self.auth = (entry.get("headers") or {}).get("Authorization", "")
        self.timeout = timeout
        self.session: str | None = None
        self._id = 0

    def _post(self, body: dict):
        self._id += 1
        body.setdefault("id", self._id)
        headers = {
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
        }
        if self.auth:
            headers["Authorization"] = self.auth
        if self.session:
            headers["Mcp-Session-Id"] = self.session
        req = urllib.request.Request(
            self.url, data=json.dumps(body).encode(), headers=headers
        )
        with urllib.request.urlopen(req, timeout=self.timeout) as r:
            hdrs = dict(r.headers)
            raw = r.read().decode("utf-8", "replace")
        return hdrs, raw

    def _init(self):
        if self.session:
            return
        hdrs, raw = self._post({
            "jsonrpc": "2.0", "method": "initialize",
            "params": {
                "protocolVersion": "2025-03-26",
                "capabilities": {},
                "clientInfo": {"name": "iron-jarvis-skydive", "version": "1.0"},
            },
        })
        self.session = hdrs.get("Mcp-Session-Id") or hdrs.get("mcp-session-id")
        self._post({"jsonrpc": "2.0", "method": "notifications/initialized"})

    def available_tools(self) -> set[str]:
        self._init()
        _, raw = self._post({"jsonrpc": "2.0", "id": 99999, "method": "tools/list", "params": {}})
        for line in raw.splitlines():
            if line.startswith("data: "):
                raw = line[6:]
                break
        try:
            doc = json.loads(raw)
            tools = (doc.get("result") or {}).get("tools") or []
            return {t.get("name", "") for t in tools if isinstance(t, dict)}
        except Exception:
            return set()

    def call(self, name: str, arguments: dict) -> str:
        if name not in ALLOWED:
            raise ValueError(f"tool not allowed: {name}")
        self._init()
        tools = self.available_tools()
        if tools and name not in tools:
            raise RuntimeError(
                f"phone-control MCP tool '{name}' is not currently exposed by {self.url} "
                "(iCode phone control service may be off; only terminal/package tools are active)"
            )
        _, raw = self._post({
            "jsonrpc": "2.0", "method": "tools/call",
            "params": {"name": name, "arguments": arguments},
        })
        for line in raw.splitlines():
            if line.startswith("data: "):
                raw = line[6:]
                break
        try:
            doc = json.loads(raw)
        except Exception:
            return raw[:4000]
        if doc.get("error"):
            raise RuntimeError(str(doc["error"])[:400])
        result = doc.get("result") or {}
        parts = [c.get("text", "") for c in result.get("content", []) if isinstance(c, dict)]
        return "\n".join(parts)[:8000]


def status(client: McpClient) -> dict:
    return {
        "adapter": "iron-jarvis-skydive-android",
        "protocol": "open-skydive/freefall v1 observe-plan-act (Android map)",
        "mcp_url": client.url,
        "read_tools": sorted(READ_TOOLS),
        "action_tools": sorted(ACTION_TOOLS),
        "voice": "J.A.R.V.I.S. (en-GB)",
        "default_mode": "dry-run",
    }


def observe(client: McpClient, visual: bool = False) -> str:
    text = client.call("phone_screen", {})
    if visual:
        text += "\n" + client.call("phone_look", {})
    return text


def plan(goal: str, screen: str) -> str:
    payload = json.dumps({
        "message": (
            "Skydive Android dry-run. Given the phone screen below and the goal, "
            "return ONLY a JSON array of 0-3 allowed tool calls with keys "
            "'tool' and 'arguments'. Allowed tools: "
            + ", ".join(sorted(ACTION_TOOLS | READ_TOOLS))
            + ". Never include credentials or destructive actions.\n"
            f"GOAL: {goal}\nSCREEN:\n{screen[:4000]}"
        ),
        "agent": "jarvis",
    }).encode()
    req = urllib.request.Request(
        HUD + "/api/chat", data=payload,
        headers={"Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, timeout=35) as r:
            return json.loads(r.read().decode()).get("reply", "")
    except Exception as e:
        return f"planner unavailable: {type(e).__name__}: {e}"


def run_actions(client: McpClient, reply: str) -> list[str]:
    start = reply.find("[")
    end = reply.rfind("]")
    if start < 0 or end <= start:
        return []
    try:
        actions = json.loads(reply[start:end + 1])
    except Exception:
        return []
    results = []
    for item in actions if isinstance(actions, list) else []:
        if not isinstance(item, dict):
            continue
        tool = item.get("tool", "")
        args = item.get("arguments", {})
        if tool not in ACTION_TOOLS:
            results.append(f"BLOCKED {tool}")
            continue
        try:
            out = client.call(tool, args if isinstance(args, dict) else {})
            results.append(f"OK {tool}: {out[:160].replace(chr(10), ' | ')}")
        except Exception as e:
            results.append(f"ERR {tool}: {type(e).__name__}: {str(e)[:160]}")
    return results


def main() -> int:
    ap = argparse.ArgumentParser(description="Android Skydive adapter")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("status")
    p_obs = sub.add_parser("observe")
    p_obs.add_argument("--visual", action="store_true")
    p_act = sub.add_parser("act")
    p_act.add_argument("tool")
    p_act.add_argument("arguments_json", nargs="?", default="{}")
    p_act.add_argument("--execute", action="store_true")
    p_turn = sub.add_parser("turn")
    p_turn.add_argument("goal")
    p_turn.add_argument("--execute", action="store_true")
    args = ap.parse_args()

    client = McpClient()
    if args.cmd == "status":
        print(json.dumps(status(client), indent=2))
        return 0
    if args.cmd == "observe":
        print(observe(client, visual=args.visual))
        return 0
    if args.cmd == "act":
        if args.tool not in ALLOWED:
            print(f"tool not allowed: {args.tool}", file=sys.stderr)
            return 2
        payload = json.loads(args.arguments_json)
        if args.tool in ACTION_TOOLS and not args.execute:
            print(json.dumps({"dry_run": True, "tool": args.tool, "arguments": payload}, indent=2))
            return 0
        print(client.call(args.tool, payload))
        return 0
    if args.cmd == "turn":
        screen = observe(client)
        reply = plan(args.goal, screen)
        print("PLAN:", reply[:2000])
        if args.execute:
            for line in run_actions(client, reply):
                print(line)
        else:
            print("(dry-run: pass --execute to run allowed actions)")
        return 0
    return 2


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as e:
        print(f"skydive unavailable: {type(e).__name__}: {str(e)[:300]}", file=sys.stderr)
        sys.exit(3)
