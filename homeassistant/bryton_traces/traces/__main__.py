"""Web server behind Home Assistant ingress."""

import argparse
import json
import logging
import re
import signal
import sys
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from . import fit
from .relief import Relief, climb
from .store import Store

SUPERVISOR = "172.30.32.2"  # the only client allowed: it has checked the Home Assistant session
MAX_UPLOAD = 10 * 1024 * 1024
STATIC = Path(__file__).parent / "static"
TYPES = {".html": "text/html", ".js": "text/javascript", ".css": "text/css"}
FILES = {f"/{p.relative_to(STATIC).as_posix()}": p for p in STATIC.rglob("*") if p.suffix in TYPES}
FILES["/"] = STATIC / "index.html"
CSP = (
    "default-src 'self'; img-src 'self' data: https://tile.openstreetmap.org; "
    "style-src 'self' 'unsafe-inline'; object-src 'none'; base-uri 'none'"
)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 60
    store: Store
    relief: Relief | None
    allow_any = False

    def handle_one_request(self):
        if not self.allow_any and self.client_address[0] != SUPERVISOR:
            self.close_connection = True
            return
        super().handle_one_request()

    def do_GET(self):
        path = self.path.split("?")[0]
        if file := FILES.get(path):
            return self._send(HTTPStatus.OK, file.read_bytes(), TYPES[file.suffix])
        if path == "/api/rides":
            return self._json(HTTPStatus.OK, self.store.all())
        if (ride_id := self._ride_id(path)) is not None:
            return self._detail(ride_id)
        self._error(HTTPStatus.NOT_FOUND, "page inconnue")

    def do_POST(self):
        if self.path != "/api/rides":
            return self._error(HTTPStatus.NOT_FOUND, "page inconnue")
        # This type cannot be sent by a form on another website.
        if self.headers.get("Content-Type") != "application/octet-stream":
            return self._error(HTTPStatus.UNSUPPORTED_MEDIA_TYPE, "type de contenu inattendu")
        data = self._body()
        if data is None:
            return
        try:
            added = self.store.add(data)
        except fit.InvalidFit as e:
            return self._error(HTTPStatus.BAD_REQUEST, str(e))
        self._json(HTTPStatus.CREATED if added else HTTPStatus.OK, {"added": added})

    def do_DELETE(self):
        ride_id = self._ride_id(self.path)
        if ride_id is None or not self.store.delete(ride_id):
            return self._error(HTTPStatus.NOT_FOUND, "sortie inconnue")
        logging.info("Sortie %s supprimée", ride_id)
        self._json(HTTPStatus.OK, {"deleted": True})

    def _detail(self, ride_id: int):
        found = self.store.get(ride_id)
        if found is None:
            return self._error(HTTPStatus.NOT_FOUND, "sortie inconnue")
        ride, data = found
        _, points = fit.read(data)
        heights = self.relief.along(points) if self.relief else None
        if heights:
            ride["ascent"], ride["descent"] = climb(heights)
        for i, p in enumerate(points):
            p["h"] = heights[i] if heights else None
        self._json(HTTPStatus.OK, {**ride, "points": points})

    def _ride_id(self, path: str) -> int | None:
        match = re.fullmatch(r"/api/rides/(\d{1,15})", path)
        return int(match[1]) if match else None

    def _body(self) -> bytes | None:
        """Accepts both plain and chunked bodies: ingress may use either."""
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            parts, total = [], 0
            while True:
                try:
                    size = int(self.rfile.readline(64).split(b";")[0], 16)
                except ValueError:
                    size = -1
                total += size
                if size < 0 or total > MAX_UPLOAD:
                    return self._refuse_body()
                if size == 0:
                    while self.rfile.readline(1024) not in (b"\r\n", b"\n", b""):
                        pass
                    return b"".join(parts)
                parts.append(self.rfile.read(size))
                self.rfile.readline(8)
        length = self.headers.get("Content-Length", "")
        if not length.isdigit() or int(length) > MAX_UPLOAD:
            return self._refuse_body()
        return self.rfile.read(int(length))

    def _refuse_body(self) -> None:
        self.close_connection = True
        self._error(HTTPStatus.REQUEST_ENTITY_TOO_LARGE, "fichier trop gros ou envoi invalide")

    def _error(self, status: HTTPStatus, message: str):
        self._json(status, {"error": message})

    def _json(self, status: HTTPStatus, value):
        self._send(status, json.dumps(value, separators=(",", ":")).encode(), "application/json")

    def _send(self, status: HTTPStatus, body: bytes, content_type: str):
        self.send_response(status)
        self.send_header("Content-Type", f"{content_type}; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-cache" if content_type != "application/json" else "no-store")
        self.send_header("Content-Security-Policy", CSP)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, format, *args):
        logging.debug(format, *args)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, default=Path("/data"))
    parser.add_argument("--port", type=int, default=8099)
    parser.add_argument("--dev", action="store_true", help="listen on this computer only, without Home Assistant")
    args = parser.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(message)s")

    options_file = args.data / "options.json"
    options = json.loads(options_file.read_text()) if options_file.exists() else {}
    Handler.store = Store(args.data / "rides.db")
    Handler.relief = Relief(args.data / "relief") if options.get("relief", True) else None
    Handler.allow_any = args.dev
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
    server = ThreadingHTTPServer(("127.0.0.1" if args.dev else "0.0.0.0", args.port), Handler)
    server.daemon_threads = True
    logging.info("Prêt, %d sorties", len(Handler.store.all()))
    server.serve_forever()


if __name__ == "__main__":
    main()
