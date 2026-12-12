#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.10"
# dependencies = ["mcp", "httpx"]
# ///
"""CouchGoblin's MCP bridge for its Remote Control API.

Configure ``COUCHGOBLIN_DEVICES`` privately as comma-separated
``name=host[:port]=token`` entries. The first device is the default; every
device-aware tool accepts an optional ``device`` name. ``PLEZY_DEVICES`` is a
legacy alias. Tokens, PINs, API keys, and passwords are passed only to the
device and are never logged or returned by this bridge.
"""
import concurrent.futures
import os
from collections.abc import Callable

import httpx

try:  # mcp 2.x
    from mcp.server import MCPServer as _Server
except ImportError:  # mcp 1.x
    from mcp.server.fastmcp import FastMCP as _Server

DEFAULT_PORT = 48650
_configured: dict[str, tuple[str, str]] | None = None
REGISTERED_TOOLS: dict[str, Callable] = {}


def _devices() -> dict[str, tuple[str, str]]:
    """Load devices only on first use so callers can configure the environment first."""
    global _configured
    if _configured is not None:
        return _configured
    devices: dict[str, tuple[str, str]] = {}
    raw = os.environ.get("COUCHGOBLIN_DEVICES", os.environ.get("PLEZY_DEVICES", ""))
    for entry in filter(None, (entry.strip() for entry in raw.split(","))):
        name, address, token = entry.split("=", 2)
        if ":" not in address:
            address = f"{address}:{DEFAULT_PORT}"
        devices[name] = (f"http://{address}", token)
    if not devices:
        raise RuntimeError("Set COUCHGOBLIN_DEVICES (name=host[:port]=token, comma separated)")
    _configured = devices
    return devices


mcp = _Server("CouchGoblin")


def _route(method: str, path: str):
    """Register an MCP tool and retain its API route for completeness tests."""
    def decorate(function: Callable) -> Callable:
        function.__plezy_route__ = (method, path)  # type: ignore[attr-defined]
        REGISTERED_TOOLS[function.__name__] = function
        return mcp.tool()(function)
    return decorate


def _call(device: str | None, method: str, path: str, body: dict | None = None) -> dict:
    devices = _devices()
    name = device or next(iter(devices))
    if name not in devices:
        return {"error": f"Unknown device {name!r}; known: {', '.join(devices)}"}
    base, token = devices[name]
    timeout = 60 if path in {"/sync/test", "/sync/pull", "/sync/push", "/connections/test"} else 20
    try:
        response = httpx.request(method, base + path, json=body, headers={"Authorization": f"Bearer {token}"}, timeout=timeout)
    except httpx.HTTPError as error:
        return {"error": f"{name} is unreachable ({error.__class__.__name__}): is CouchGoblin open with Remote Control on?"}
    try:
        data = response.json()
    except ValueError:
        data = {"error": response.text}
    if response.status_code >= 400 and "error" not in data:
        data["error"] = f"HTTP {response.status_code}"
    return data


@mcp.tool()
def list_devices() -> list[dict]:
    """List configured devices and their status; the first configured device is the default."""
    devices = _devices()
    def one(name: str) -> dict:
        data = _call(name, "GET", "/status")
        return {"device": name, "address": devices[name][0], "reachable": "error" not in data, **data}
    with concurrent.futures.ThreadPoolExecutor(len(devices)) as pool:
        return list(pool.map(one, devices))


@mcp.tool()
def scan_network(subnet: str) -> list[str]:
    """Find Remote Control listeners in a /24 subnet such as ``10.30.0``; each still needs its own token."""
    prefix = subnet.rstrip(".")
    def probe(host: str) -> str | None:
        try:
            response = httpx.get(f"http://{host}:{DEFAULT_PORT}/status", timeout=1.5)
        except httpx.HTTPError:
            return None
        return host if response.status_code == 401 and "token" in response.text else None
    with concurrent.futures.ThreadPoolExecutor(64) as pool:
        return [host for host in pool.map(probe, (f"{prefix}.{number}" for number in range(1, 255))) if host]


def _body(**kwargs: object) -> dict:
    return {key: value for key, value in kwargs.items() if value is not None}


@_route("GET", "/status")
def status(device: str | None = None) -> dict:
    """Get the current screen, back stack, active profile, and playback state."""
    return _call(device, "GET", "/status")


@_route("POST", "/play")
def play(query: str, device: str | None = None) -> dict:
    """Play a library title by name; pass the title as ``query``."""
    return _call(device, "POST", "/play", {"query": query})


@_route("POST", "/search")
def search(query: str, device: str | None = None) -> dict:
    """Search the device libraries; pass the text to search as ``query``."""
    return _call(device, "POST", "/search", {"query": query})


@_route("POST", "/player")
def player(command: str, seconds: float | None = None, percent: float | None = None, device: str | None = None) -> dict:
    """Control playback: pause, play, toggle, stop, next, previous, seek_to, seek_by, or volume; pass seconds or percent when required."""
    return _call(device, "POST", "/player", _body(command=command, seconds=seconds, percent=percent))


@_route("GET", "/schema")
def schema(device: str | None = None) -> dict:
    """Get the full API schema: endpoints, settings, lock gates, services, screens, and sidebar shortcuts."""
    return _call(device, "GET", "/schema")

@_route("GET", "/settings")
def get_settings(filter: str | None = None, device: str | None = None) -> dict:
    """Get portable settings. ``filter`` filters returned keys locally; it is not a query string."""
    data = _call(device, "GET", "/settings")
    if filter and "settings" in data:
        data["settings"] = [setting for setting in data["settings"] if filter.lower() in setting["key"].lower()]
    return data


@_route("POST", "/settings/get")
def get_settings_by_keys(keys: list[str], device: str | None = None) -> dict:
    """Get selected portable settings; pass exact keys in ``keys``."""
    return _call(device, "POST", "/settings/get", {"keys": keys})


@_route("POST", "/settings")
def set_setting(key: str, value: bool | int | float | str | list | dict | None, device: str | None = None) -> dict:
    """Set one portable setting with its exact ``key`` and type-correct ``value``."""
    return _call(device, "POST", "/settings", {"key": key, "value": value})


@_route("POST", "/settings")
def set_settings(values: dict, device: str | None = None) -> dict:
    """Atomically set settings as ``values={setting_key: value}``."""
    return _call(device, "POST", "/settings", {"values": values})


@_route("GET", "/settings/export")
def export_settings(device: str | None = None) -> dict:
    """Export portable settings in the settings-sync document format."""
    return _call(device, "GET", "/settings/export")


@_route("POST", "/settings/import")
def import_settings(document: dict, device: str | None = None) -> dict:
    """Import a settings-sync ``document`` previously exported from a device."""
    return _call(device, "POST", "/settings/import", {"document": document})

@_route("GET", "/lock")
def lock_status(device: str | None = None) -> dict:
    """Get PIN-lock status, enabled gates, protected libraries, and idle timeout."""
    return _call(device, "GET", "/lock")


@_route("POST", "/lock/lock")
def lock(device: str | None = None) -> dict:
    """Relock the device immediately."""
    return _call(device, "POST", "/lock/lock")


@_route("POST", "/lock/unlock")
def unlock(pin: str, device: str | None = None) -> dict:
    """Unlock with write-only ``pin`` without opening a TV prompt."""
    return _call(device, "POST", "/lock/unlock", {"pin": pin})


@_route("POST", "/lock/gates")
def set_lock_gates(gates: dict[str, bool], device: str | None = None) -> dict:
    """Set feature gates as ``{GATE_NAME: enabled}``; device must already be unlocked."""
    return _call(device, "POST", "/lock/gates", {"gates": gates})


@_route("POST", "/lock/libraries")
def set_protected_libraries(libraries: dict[str, bool], device: str | None = None) -> dict:
    """Set PIN-protected libraries as ``{library_key: protected}``; device must be unlocked."""
    return _call(device, "POST", "/lock/libraries", {"libraries": libraries})


@_route("POST", "/lock/idle")
def set_lock_idle(minutes: int, device: str | None = None) -> dict:
    """Set automatic relock ``minutes`` using a choice advertised by lock_status."""
    return _call(device, "POST", "/lock/idle", {"minutes": minutes})

@_route("GET", "/sync")
def sync_status(device: str | None = None) -> dict:
    """Get settings-sync configuration and state (never its token)."""
    return _call(device, "GET", "/sync")


@_route("POST", "/sync/config")
def configure_sync(provider: str, owner: str, repo: str, base_url: str | None = None, branch: str | None = None, path_prefix: str | None = None, token: str | None = None, device: str | None = None) -> dict:
    """Save sync repository configuration. Pass provider, owner, repo and optional base_url, branch, path_prefix, or write-only token."""
    return _call(device, "POST", "/sync/config", _body(provider=provider, owner=owner, repo=repo, baseUrl=base_url, branch=branch, pathPrefix=path_prefix, token=token))


@_route("POST", "/sync/token")
def set_sync_token(token: str, device: str | None = None) -> dict:
    """Store a write-only settings-sync ``token``."""
    return _call(device, "POST", "/sync/token", {"token": token})


@_route("POST", "/sync/test")
def test_sync(device: str | None = None) -> dict:
    """Test the saved settings-sync connection (up to 60 seconds)."""
    return _call(device, "POST", "/sync/test")


@_route("POST", "/sync/preview")
def preview_sync(device: str | None = None) -> dict:
    """Prepare a server-side pull plan and return its plan ID and differences."""
    return _call(device, "POST", "/sync/preview")


@_route("POST", "/sync/pull")
def pull_sync(plan_id: str, keys: list[str] | None = None, device: str | None = None) -> dict:
    """Apply prepared ``plan_id``; optionally limit it to ``keys`` (up to 60 seconds)."""
    return _call(device, "POST", "/sync/pull", _body(planId=plan_id, keys=keys))


@_route("POST", "/sync/push")
def push_sync(device: str | None = None) -> dict:
    """Push local settings changes (up to 60 seconds)."""
    return _call(device, "POST", "/sync/push")


@_route("POST", "/sync/disable")
def disable_sync(device: str | None = None) -> dict:
    """Disable settings sync and delete its stored token."""
    return _call(device, "POST", "/sync/disable")


@_route("GET", "/backup")
def backup_snapshot(device: str | None = None) -> dict:
    """Get a settings-only Backup & Sync snapshot (never sign-ins, API keys or the PIN); locked with settings sync."""
    return _call(device, "GET", "/backup")

@_route("GET", "/connections")
def list_connections(device: str | None = None) -> dict:
    """List configured service connections without credentials."""
    return _call(device, "GET", "/connections")


@_route("POST", "/connections")
def set_connection(service: str, url: str, api_key: str | None = None, username: str | None = None, password: str | None = None, device: str | None = None) -> dict:
    """Configure service and url plus optional write-only api_key, username, and password."""
    return _call(device, "POST", "/connections", _body(service=service, url=url, apiKey=api_key, username=username, password=password))


@_route("POST", "/connections/remove")
def remove_connection(service: str, device: str | None = None) -> dict:
    """Remove active-profile connection for ``service``."""
    return _call(device, "POST", "/connections/remove", {"service": service})


@_route("POST", "/connections/test")
def test_connection(service: str, device: str | None = None) -> dict:
    """Test saved ``service`` connection (up to 60 seconds)."""
    return _call(device, "POST", "/connections/test", {"service": service})


@_route("POST", "/connections/seerr-import")
def import_connections_from_seerr(device: str | None = None) -> dict:
    """Import Sonarr and Radarr connections from stored Seerr settings."""
    return _call(device, "POST", "/connections/seerr-import")

@_route("POST", "/calendar")
def calendar(from_date: str, to: str, services: list[str] | None = None, kinds: list[str] | None = None, missing_only: bool | None = None, device: str | None = None) -> dict:
    """Get ISO date-range events from ``from_date`` through ``to``; optional services, kinds, missing_only."""
    return _call(device, "POST", "/calendar", _body(**{"from": from_date, "to": to, "services": services, "kinds": kinds, "missingOnly": missing_only}))


@_route("GET", "/arr/queue")
def arr_queue(device: str | None = None) -> dict:
    """Get current Sonarr and Radarr queues."""
    return _call(device, "GET", "/arr/queue")


@_route("POST", "/arr/queue/remove")
def remove_arr_queue_item(service: str, id: int, delete_data: bool, blocklist: bool | None = None, device: str | None = None) -> dict:
    """Remove Arr queue item ``id``; required ``delete_data``, optional ``blocklist``."""
    return _call(device, "POST", "/arr/queue/remove", _body(service=service, id=id, deleteData=delete_data, blocklist=blocklist))


@_route("GET", "/downloads/clients")
def download_clients(device: str | None = None) -> dict:
    """Get download-client queues and Tautulli activity."""
    return _call(device, "GET", "/downloads/clients")


@_route("POST", "/downloads/pause")
def pause_download(service: str, paused: bool, id: str | None = None, device: str | None = None) -> dict:
    """Pause/resume a client or optional item ``id`` using ``paused``."""
    return _call(device, "POST", "/downloads/pause", _body(service=service, id=id, paused=paused))


@_route("POST", "/downloads/remove")
def remove_download(service: str, id: str, delete_data: bool, device: str | None = None) -> dict:
    """Remove download item ``id``; required ``delete_data`` has no default."""
    return _call(device, "POST", "/downloads/remove", {"service": service, "id": id, "deleteData": delete_data})

@_route("GET", "/profiles")
def list_profiles(device: str | None = None) -> dict:
    """List profiles and their protection state."""
    return _call(device, "GET", "/profiles")


@_route("POST", "/profiles/switch")
def switch_profile(id: str, pin: str | None = None, device: str | None = None) -> dict:
    """Switch to profile ``id``; protected profiles require write-only ``pin``."""
    return _call(device, "POST", "/profiles/switch", _body(id=id, pin=pin))


@_route("GET", "/libraries")
def list_libraries(device: str | None = None) -> dict:
    """List visible libraries in saved order."""
    return _call(device, "GET", "/libraries")


@_route("POST", "/libraries")
def update_libraries(hidden: dict[str, bool] | None = None, order: list[str] | None = None, device: str | None = None) -> dict:
    """Update hidden libraries and/or library ``order``."""
    return _call(device, "POST", "/libraries", _body(hidden=hidden, order=order))


@_route("GET", "/on-deck")
def on_deck(device: str | None = None) -> dict:
    """Get Continue Watching items available to the active profile."""
    return _call(device, "GET", "/on-deck")


@_route("POST", "/item")
def item(key: str, device: str | None = None) -> dict:
    """Fetch an item by global ``key``."""
    return _call(device, "POST", "/item", {"key": key})


@_route("POST", "/item/watched")
def mark_watched(key: str, watched: bool, device: str | None = None) -> dict:
    """Mark item ``key`` watched/unwatched with ``watched``."""
    return _call(device, "POST", "/item/watched", {"key": key, "watched": watched})

@_route("POST", "/navigate")
def navigate(to: str, tab: str | None = None, page: str | None = None, key: str | None = None, device: str | None = None) -> dict:
    """Go to back, home, libraries, live_tv, downloads, explore, search, settings, requests, calendar, media_manager (tab), server_health, settings_page (page), library (key), or item (key)."""
    return _call(device, "POST", "/navigate", _body(to=to, tab=tab, page=page, key=key))


@_route("GET", "/sidebar")
def sidebar(device: str | None = None) -> dict:
    """Get pinned and available sidebar shortcut IDs."""
    return _call(device, "GET", "/sidebar")


@_route("POST", "/sidebar")
def set_sidebar(pinned: list[str], device: str | None = None) -> dict:
    """Set the full ordered list of pinned sidebar shortcut IDs."""
    return _call(device, "POST", "/sidebar", {"pinned": pinned})


@_route("POST", "/sidebar/pins")
def reorder_sidebar_pins(order: list[str], device: str | None = None) -> dict:
    """Reorder pinned sidebar library keys without dropping offline pins."""
    return _call(device, "POST", "/sidebar/pins", {"order": order})


@_route("POST", "/sidebar/pin")
def pin_sidebar(id: str, device: str | None = None) -> dict:
    """Pin sidebar shortcut ``id``."""
    return _call(device, "POST", "/sidebar/pin", {"id": id})


@_route("POST", "/sidebar/unpin")
def unpin_sidebar(id: str, device: str | None = None) -> dict:
    """Unpin sidebar shortcut ``id``."""
    return _call(device, "POST", "/sidebar/unpin", {"id": id})


@_route("GET", "/diagnostics")
def diagnostics(device: str | None = None) -> dict:
    """Get application and server-health diagnostics."""
    return _call(device, "GET", "/diagnostics")


@_route("POST", "/logs")
def logs(lines: int | None = None, device: str | None = None) -> dict:
    """Get redacted logs; optionally request ``lines`` (maximum 500)."""
    return _call(device, "POST", "/logs", _body(lines=lines))


if __name__ == "__main__":
    mcp.run()
