#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.10"
# dependencies = ["mcp", "httpx"]
# ///
"""Fork: an MCP server over a Plezy device's remote-control API (Settings > General > Remote Control).

Configure with environment variables, never a committed file:
  PLEZY_DEVICES  name=host[:port]=token entries separated by commas,
                 e.g. "bedroom=10.30.0.120=abcd-efgh-jkmn-pqrs,mac=127.0.0.1=..."
The first device is the default; every tool takes an optional `device` name.
"""
import os

import httpx

try:  # mcp 2.x
    from mcp.server import MCPServer as _Server
except ImportError:  # mcp 1.x
    from mcp.server.fastmcp import FastMCP as _Server

DEFAULT_PORT = 48650


def _devices() -> dict[str, tuple[str, str]]:
    devices: dict[str, tuple[str, str]] = {}
    for entry in filter(None, (e.strip() for e in os.environ.get("PLEZY_DEVICES", "").split(","))):
        name, address, token = entry.split("=", 2)
        if ":" not in address:
            address = f"{address}:{DEFAULT_PORT}"
        devices[name] = (f"http://{address}", token)
    if not devices:
        raise RuntimeError("Set PLEZY_DEVICES (name=host[:port]=token, comma separated)")
    return devices


DEVICES = _devices()
mcp = _Server("plezy")


def _call(device: str | None, method: str, path: str, body: dict | None = None) -> dict:
    name = device or next(iter(DEVICES))
    if name not in DEVICES:
        return {"error": f"Unknown device {name!r}; known: {', '.join(DEVICES)}"}
    base, token = DEVICES[name]
    try:
        response = httpx.request(method, base + path, json=body, headers={"Authorization": f"Bearer {token}"}, timeout=20)
    except httpx.HTTPError as e:
        return {"error": f"{name} is unreachable ({e.__class__.__name__}): is Plezy open with Remote Control on?"}
    try:
        data = response.json()
    except ValueError:
        data = {"error": response.text}
    if response.status_code >= 400 and "error" not in data:
        data["error"] = f"HTTP {response.status_code}"
    return data


@mcp.tool()
def list_devices() -> list[str]:
    """The Plezy devices this server can control (the first is the default)."""
    return list(DEVICES)


@mcp.tool()
def status(device: str | None = None) -> dict:
    """What the device shows: the screen, back stack, active profile, and what plays (title, paused, position)."""
    return _call(device, "GET", "/status")


@mcp.tool()
def play(query: str, device: str | None = None) -> dict:
    """Play a movie or show by name ("Parks and Recreation"): resumes a show where it was left. A title not in the
    libraries opens its Seerr page so it can be requested."""
    return _call(device, "POST", "/play", {"query": query})


@mcp.tool()
def search(query: str, device: str | None = None) -> dict:
    """Search the device's libraries; returns titles, years and kinds."""
    return _call(device, "POST", "/search", {"query": query})


@mcp.tool()
def player(command: str, seconds: float | None = None, percent: float | None = None, device: str | None = None) -> dict:
    """Control what plays. command: pause, play, toggle, stop, next, previous, seek_to (seconds), seek_by
    (seconds, negative to go back), volume (percent 0-100)."""
    body: dict = {"command": command}
    if seconds is not None:
        body["seconds"] = seconds
    if percent is not None:
        body["percent"] = percent
    return _call(device, "POST", "/player", body)


@mcp.tool()
def navigate(to: str, device: str | None = None) -> dict:
    """Go to a screen: home, libraries, live_tv, downloads, explore, search, settings, requests, back."""
    return _call(device, "POST", "/navigate", {"to": to})


@mcp.tool()
def get_settings(filter: str | None = None, device: str | None = None) -> dict:
    """The device's settings (key, value, default). `filter` keeps keys containing it."""
    data = _call(device, "GET", "/settings")
    if filter and "settings" in data:
        data["settings"] = [s for s in data["settings"] if filter.lower() in s["key"].lower()]
    return data


@mcp.tool()
def set_setting(key: str, value: bool | int | float | str | list | None, device: str | None = None) -> dict:
    """Change one setting by key (see get_settings); the value must match the setting's type."""
    return _call(device, "POST", "/settings", {"key": key, "value": value})


if __name__ == "__main__":
    mcp.run()
