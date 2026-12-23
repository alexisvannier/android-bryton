"""Run with: uv run --no-project --with fitdecode==0.11.0 python -m unittest discover -s tests -t ."""

import gzip
import http.client
import json
import struct
import tempfile
import threading
import unittest
from http.server import ThreadingHTTPServer
from pathlib import Path
from unittest import mock

from traces import relief
from traces.__main__ import Handler
from traces.fit import InvalidFit, read
from traces.store import Store

# Real rides, which stay on this computer.
RIDES = sorted((Path(__file__).parents[3] / "fit").glob("*.fit"))
OCTETS = {"Content-Type": "application/octet-stream"}


def tile(height) -> bytes:
    row = [struct.pack(">3601h", *[height(r, c) for c in range(relief.SIDE)]) for r in (0,)][0]
    return row * relief.SIDE


class ReliefTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.relief = relief.Relief(Path(self.folder.name))

    def test_interpolates_between_cells(self):
        (Path(self.folder.name) / "N48E002.hgt").write_bytes(tile(lambda r, c: c))  # rises by 1 m per cell to the east
        points = [{"lat": 48.5, "lon": 2 + (100.5) / 3600, "d": 0.0}]
        self.assertAlmostEqual(self.relief.along(points)[0], 100.5, places=1)

    def test_rows_go_from_north_to_south(self):
        data = struct.pack(">h", 10) * relief.SIDE + struct.pack(">h", 0) * relief.SIDE * (relief.SIDE - 1)
        (Path(self.folder.name) / "N48E002.hgt").write_bytes(data)
        north, south = {"lat": 48.99999, "lon": 2.5, "d": 0.0}, {"lat": 48.1, "lon": 2.5, "d": 9000.0}
        self.assertEqual(self.relief.along([north, south]), [9.6, 0.0])

    def test_download_asks_for_the_tile_only_and_failure_is_not_fatal(self):
        points = [{"lat": -0.5, "lon": -1.5, "d": 0.0}]
        with mock.patch("urllib.request.urlopen", side_effect=OSError("hors ligne")) as get:
            self.assertIsNone(self.relief.along(points))
            self.assertIsNone(self.relief.along(points))
        self.assertEqual(get.call_count, 1)
        self.assertTrue(get.call_args[0][0].full_url.endswith("/skadi/S01/S01W002.hgt.gz"))

    def test_climb_ignores_noise(self):
        self.assertEqual(relief.climb([50, 52, 50, 53, 50]), (0, 0))
        self.assertEqual(relief.climb([50, 70, None, 60, 90]), (50, 10))


@unittest.skipUnless(len(RIDES) > 2, "no local rides")
class ServerTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "rides.db"
        self.handler = type("TestHandler", (Handler,), {"store": Store(self.path), "relief": None, "allow_any": True})
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), self.handler)
        self.server.daemon_threads = True
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def call(self, method, path, body=None, headers={}, **options):
        c = http.client.HTTPConnection(*self.server.server_address, timeout=5)
        try:
            c.request(method, path, body, headers, **options)
            r = c.getresponse()
            return r.status, json.loads(r.read())
        finally:
            c.close()

    def test_add_list_open_delete(self):
        data = RIDES[-1].read_bytes()
        self.assertEqual(self.call("POST", "/api/rides", data, OCTETS), (201, {"added": True}))
        self.assertEqual(self.call("POST", "/api/rides", data, OCTETS), (200, {"added": False}))
        [ride] = self.call("GET", "/api/rides")[1]
        status, detail = self.call("GET", f"/api/rides/{ride['id']}")
        self.assertEqual(status, 200)
        self.assertEqual(len(detail["points"]), len(read(data)[1]))
        self.assertEqual(self.call("DELETE", f"/api/rides/{ride['id']}")[0], 200)
        self.assertEqual(self.call("GET", "/api/rides"), (200, []))
        self.assertEqual(self.call("DELETE", f"/api/rides/{ride['id']}")[0], 404)
        self.assertNotIn(data[200:400], self.path.read_bytes())

    def test_chunked_upload(self):
        data = RIDES[0].read_bytes()
        parts = iter([data[:1000], data[1000:]])
        self.assertEqual(self.call("POST", "/api/rides", parts, OCTETS, encode_chunked=True)[0], 201)

    def test_bad_uploads_are_refused(self):
        damaged = bytearray(RIDES[0].read_bytes())
        damaged[300] ^= 1
        self.assertEqual(self.call("POST", "/api/rides", bytes(damaged), OCTETS)[0], 400)
        self.assertEqual(self.call("POST", "/api/rides", b"bonjour", OCTETS)[0], 400)
        self.assertEqual(self.call("POST", "/api/rides", b"", OCTETS)[0], 400)
        self.assertEqual(self.call("POST", "/api/rides", b"x", {"Content-Type": "text/plain"})[0], 415)
        self.assertEqual(self.call("POST", "/api/rides", b"x", {**OCTETS, "Content-Length": "99999999"})[0], 413)
        self.assertEqual(self.call("GET", "/api/rides"), (200, []))

    def test_files_outside_static_are_not_served(self):
        self.assertEqual(self.call("GET", "/../store.py")[0], 404)

    def test_only_the_supervisor_may_connect(self):
        self.handler.allow_any = False
        with self.assertRaises((http.client.RemoteDisconnected, ConnectionResetError)):
            self.call("GET", "/api/rides")

    def test_every_ride_is_readable(self):
        for path in RIDES:
            summary, points = read(path.read_bytes())
            self.assertTrue(points and summary["start"], path.name)


if __name__ == "__main__":
    unittest.main()
