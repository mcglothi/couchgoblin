"""Smoke test the MCP bridge.

Run from the repository root:
``uv run --with mcp --with httpx python -m unittest tools/plezy-mcp/test_plezy_mcp.py``
"""
import importlib.util
import json
import os
import re
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
BRIDGE = ROOT / "tools" / "plezy-mcp" / "plezy_mcp.py"
KOTLIN = ROOT / "shared" / "src" / "commonMain" / "kotlin" / "com" / "edde746" / "plezy" / "app"


class FakeDevice(BaseHTTPRequestHandler):
    token = "test-token"
    calls: list[tuple[str, str, object]] = []

    def log_message(self, format, *args):
        pass

    def _reply(self, code: int, body: dict):
        raw = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _handle(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = json.loads(self.rfile.read(length)) if length else None
        self.__class__.calls.append((self.command, self.path, body))
        if self.headers.get("Authorization") != f"Bearer {self.token}":
            self._reply(401, {"error": "Unauthorized"})
        elif self.path == "/lock/unlock" and body == {"pin": "wrong"}:
            self._reply(403, {"error": "Incorrect PIN", "gate": "PIN"})
        elif self.path == "/settings":
            self._reply(200, {"settings": [{"key": "video", "value": 1}]})
        else:
            self._reply(200, {"ok": True})

    do_GET = _handle
    do_POST = _handle


class PlezyMcpSmokeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), FakeDevice)
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        host, port = cls.server.server_address
        cls.old_devices = os.environ.pop("COUCHGOBLIN_DEVICES", None)
        cls.old_legacy_devices = os.environ.pop("PLEZY_DEVICES", None)
        os.environ.pop("PLEZY_DEVICES", None)
        # Import without configuration: device parsing must be lazy.
        spec = importlib.util.spec_from_file_location("plezy_mcp_smoke", BRIDGE)
        cls.bridge = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.bridge)
        os.environ["COUCHGOBLIN_DEVICES"] = f"test={host}:{port}={FakeDevice.token}"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.thread.join()
        cls.server.server_close()
        if cls.old_devices is None:
            os.environ.pop("COUCHGOBLIN_DEVICES", None)
        else:
            os.environ["COUCHGOBLIN_DEVICES"] = cls.old_devices
        if cls.old_legacy_devices is None:
            os.environ.pop("PLEZY_DEVICES", None)
        else:
            os.environ["PLEZY_DEVICES"] = cls.old_legacy_devices

    def call(self, function, *args, **kwargs):
        before = len(FakeDevice.calls)
        result = function(*args, **kwargs)
        self.assertEqual(len(FakeDevice.calls), before + 1, function.__name__)
        return result, FakeDevice.calls[-1]

    def assert_call(self, function, method, path, body=None, *args, **kwargs):
        result, call = self.call(function, *args, **kwargs)
        self.assertEqual((method, path, body), call, function.__name__)
        self.assertNotIn("error", result, function.__name__)

    def test_every_route_tool_calls_its_endpoint(self):
        b = self.bridge
        cases = [
            (b.status, "GET", "/status", None, (), {}), (b.play, "POST", "/play", {"query": "Alien"}, ("Alien",), {}),
            (b.search, "POST", "/search", {"query": "Alien"}, ("Alien",), {}), (b.player, "POST", "/player", {"command": "seek_to", "seconds": 12.5, "percent": 40}, ("seek_to", 12.5, 40), {}),
            (b.schema, "GET", "/schema", None, (), {}), (b.get_settings, "GET", "/settings", None, (), {}),
            (b.get_settings_by_keys, "POST", "/settings/get", {"keys": ["video"]}, (["video"],), {}),
            (b.set_setting, "POST", "/settings", {"key": "video", "value": True}, ("video", True), {}),
            (b.set_settings, "POST", "/settings", {"values": {"video": True}}, ({"video": True},), {}),
            (b.export_settings, "GET", "/settings/export", None, (), {}), (b.import_settings, "POST", "/settings/import", {"document": {"syncFormat": 1}}, ({"syncFormat": 1},), {}),
            (b.lock_status, "GET", "/lock", None, (), {}), (b.lock, "POST", "/lock/lock", None, (), {}),
            (b.unlock, "POST", "/lock/unlock", {"pin": "1234"}, ("1234",), {}), (b.set_lock_gates, "POST", "/lock/gates", {"gates": {"CALENDAR": True}}, ({"CALENDAR": True},), {}),
            (b.set_protected_libraries, "POST", "/lock/libraries", {"libraries": {"movies": True}}, ({"movies": True},), {}), (b.set_lock_idle, "POST", "/lock/idle", {"minutes": 5}, (5,), {}),
            (b.sync_status, "GET", "/sync", None, (), {}), (b.configure_sync, "POST", "/sync/config", {"provider": "forgejo", "owner": "me", "repo": "settings", "baseUrl": "https://forgejo.example", "branch": "main", "pathPrefix": "plezy", "token": "sync-secret"}, ("forgejo", "me", "settings", "https://forgejo.example", "main", "plezy", "sync-secret"), {}),
            (b.set_sync_token, "POST", "/sync/token", {"token": "sync-secret"}, ("sync-secret",), {}), (b.test_sync, "POST", "/sync/test", None, (), {}), (b.preview_sync, "POST", "/sync/preview", None, (), {}),
            (b.pull_sync, "POST", "/sync/pull", {"planId": "plan", "keys": ["video"]}, ("plan", ["video"]), {}), (b.push_sync, "POST", "/sync/push", None, (), {}), (b.disable_sync, "POST", "/sync/disable", None, (), {}),
            (b.backup_snapshot, "GET", "/backup", None, (), {}),
            (b.list_connections, "GET", "/connections", None, (), {}), (b.set_connection, "POST", "/connections", {"service": "sonarr", "url": "http://sonarr", "apiKey": "api-secret", "username": "user", "password": "password-secret"}, ("sonarr", "http://sonarr", "api-secret", "user", "password-secret"), {}),
            (b.remove_connection, "POST", "/connections/remove", {"service": "sonarr"}, ("sonarr",), {}), (b.test_connection, "POST", "/connections/test", {"service": "sonarr"}, ("sonarr",), {}), (b.import_connections_from_seerr, "POST", "/connections/seerr-import", None, (), {}),
            (b.calendar, "POST", "/calendar", {"from": "2026-01-01", "to": "2026-01-02", "services": ["sonarr"], "kinds": ["episode"], "missingOnly": True}, ("2026-01-01", "2026-01-02", ["sonarr"], ["episode"], True), {}),
            (b.arr_queue, "GET", "/arr/queue", None, (), {}), (b.remove_arr_queue_item, "POST", "/arr/queue/remove", {"service": "sonarr", "id": 1, "deleteData": True, "blocklist": False}, ("sonarr", 1, True, False), {}),
            (b.download_clients, "GET", "/downloads/clients", None, (), {}), (b.pause_download, "POST", "/downloads/pause", {"service": "qb", "id": "1", "paused": True}, ("qb", True, "1"), {}), (b.remove_download, "POST", "/downloads/remove", {"service": "qb", "id": "1", "deleteData": False}, ("qb", "1", False), {}),
            (b.list_profiles, "GET", "/profiles", None, (), {}), (b.switch_profile, "POST", "/profiles/switch", {"id": "kids", "pin": "1234"}, ("kids", "1234"), {}), (b.list_libraries, "GET", "/libraries", None, (), {}),
            (b.update_libraries, "POST", "/libraries", {"hidden": {"movies": True}, "order": ["tv"]}, ({"movies": True}, ["tv"]), {}), (b.on_deck, "GET", "/on-deck", None, (), {}), (b.item, "POST", "/item", {"key": "server:item"}, ("server:item",), {}), (b.mark_watched, "POST", "/item/watched", {"key": "server:item", "watched": True}, ("server:item", True), {}),
            (b.navigate, "POST", "/navigate", {"to": "settings_page", "tab": "connections", "page": "APPEARANCE", "key": "server:item"}, ("settings_page", "connections", "APPEARANCE", "server:item"), {}),
            (b.sidebar, "GET", "/sidebar", None, (), {}), (b.set_sidebar, "POST", "/sidebar", {"pinned": ["HOME"]}, (["HOME"],), {}), (b.reorder_sidebar_pins, "POST", "/sidebar/pins", {"order": ["a"]}, (["a"],), {}), (b.pin_sidebar, "POST", "/sidebar/pin", {"id": "HOME"}, ("HOME",), {}), (b.unpin_sidebar, "POST", "/sidebar/unpin", {"id": "HOME"}, ("HOME",), {}),
            (b.diagnostics, "GET", "/diagnostics", None, (), {}), (b.logs, "POST", "/logs", {"lines": 10}, (10,), {}),
        ]
        for function, method, path, body, args, kwargs in cases:
            with self.subTest(tool=function.__name__):
                self.assert_call(function, method, path, body, *args, **kwargs)

    def test_authorization_and_lock_error_pass_through(self):
        self.bridge._configured = {"bad": (f"http://127.0.0.1:{self.server.server_port}", "wrong-token")}
        self.assertEqual(self.bridge.status("bad"), {"error": "Unauthorized"})
        self.bridge._configured = None
        response, call = self.call(self.bridge.unlock, "wrong")
        self.assertEqual(("POST", "/lock/unlock", {"pin": "wrong"}), call)
        self.assertEqual(response, {"error": "Incorrect PIN", "gate": "PIN"})

    def test_kotlin_routes_all_have_registered_tools(self):
        kotlin_routes = set()
        pattern = re.compile(r'ControlRoute\(\s*"([A-Z]+)",\s*"([^"]+)"', re.DOTALL)
        for source in KOTLIN.glob("*Control.kt"):
            kotlin_routes.update(pattern.findall(source.read_text()))
        tool_routes = {tool.__plezy_route__ for tool in self.bridge.REGISTERED_TOOLS.values()}
        self.assertSetEqual(kotlin_routes, tool_routes)


if __name__ == "__main__":
    unittest.main()
