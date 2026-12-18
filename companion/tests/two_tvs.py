"""Two loopback-only fixtures for checking the actual web UI in a phone emulator."""
import json
import threading
from contextlib import ExitStack
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

PAGE = Path(__file__).resolve().parents[2] / "shared/src/commonMain/resources/web-config.html"


def handler(name, token):
    pins = set()

    class TV(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass  # Never log request headers or URLs.

        def reply(self, data, code=200):
            html = isinstance(data, bytes)
            body = data if html else json.dumps(data).encode()
            self.send_response(code)
            self.send_header("Content-Type", ("text/html" if html else "application/json") + "; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def authenticated(self):
            if self.headers.get("Authorization") == "Bearer " + token:
                return True
            self.reply({"error": "Pair this TV again"}, 401)
            return False

        def do_GET(self):
            if self.path == "/":
                return self.reply(PAGE.read_bytes())
            if not self.authenticated():
                return
            if self.path == "/status":
                return self.reply({"device": name, "platform": "Test fixture", "appVersion": "Demo"})
            if self.path == "/settings":
                return self.reply({"settings": [dict(key="hide_spoilers", value=False, default=False,
                    type="boolean", control="toggle", section="Appearance", title="Hide spoilers")]})
            if self.path == "/settings/pins":
                return self.reply({"keys": sorted(pins)})
            self.reply({})

        def do_POST(self):
            if not self.authenticated():
                return
            if self.path != "/settings/pins":
                return self.reply({"error": "Fixture supports pinning only"}, 404)
            size = int(self.headers.get("Content-Length", 0))
            if not 0 < size <= 1024:
                return self.reply({}, 400)
            data = json.loads(self.rfile.read(size))
            if data.get("key") != "hide_spoilers" or type(data.get("pinned")) is not bool:
                return self.reply({}, 400)
            (pins.add if data["pinned"] else pins.discard)(data["key"])
            self.reply({"keys": sorted(pins)})

    return TV


if __name__ == "__main__":
    with ExitStack() as stack:
        for port, room, fixture in [(18731, "Cinema", "demo-cinema"), (18732, "Den", "demo-den")]:
            server = stack.enter_context(ThreadingHTTPServer(("127.0.0.1", port), handler(room, fixture)))
            threading.Thread(target=server.serve_forever, daemon=True).start()
            stack.callback(server.shutdown)
            print(f"{room}  http://10.0.2.2:{port}/#t={fixture}", flush=True)
        try:
            threading.Event().wait()
        except KeyboardInterrupt:
            pass
