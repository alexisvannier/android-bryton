"""Ground elevation from 1° terrain tiles (about 30 m resolution), stored locally.

The Rider One records no altitude. Only the tile name, such as N48E002, is ever requested.
"""

import gzip
import logging
import math
import struct
import threading
import time
import urllib.request
from pathlib import Path

URL = "https://s3.amazonaws.com/elevation-tiles-prod/skadi/{band}/{name}.hgt.gz"
SIDE = 3601
SIZE = SIDE * SIDE * 2
VOID = -32768
RETRY_AFTER = 300
SMOOTHING_M = 300  # terrain data is noisy: smooth it, then ignore small bumps
MIN_CLIMB_M = 5


class Relief:
    def __init__(self, folder: Path):
        self.folder = folder
        self.lock = threading.Lock()
        self.failed: dict[str, float] = {}

    def along(self, points: list[dict]) -> list[float | None] | None:
        """Smoothed elevation of each point, or None if the terrain is not available."""
        tiles = {_tile(p) for p in points if p["lat"] is not None}
        files = {}
        try:
            for tile in tiles:
                path = self._fetch(tile)
                if path is None:
                    return None
                files[tile] = path.open("rb")
            raw = [None if p["lat"] is None else _height(files[_tile(p)], p["lat"], p["lon"]) for p in points]
        finally:
            for f in files.values():
                f.close()
        return _smooth(points, raw) if any(h is not None for h in raw) else None

    def _fetch(self, tile: tuple[int, int]) -> Path | None:
        lat, lon = tile
        band = f"{'N' if lat >= 0 else 'S'}{abs(lat):02d}"
        name = f"{band}{'E' if lon >= 0 else 'W'}{abs(lon):03d}"
        path = self.folder / f"{name}.hgt"
        with self.lock:
            if path.exists():
                return path
            if time.monotonic() - self.failed.get(name, -RETRY_AFTER) < RETRY_AFTER:
                return None
            try:
                request = urllib.request.Request(URL.format(band=band, name=name), headers={"User-Agent": "bryton-traces/0.1"})
                with urllib.request.urlopen(request, timeout=20) as response:
                    data = gzip.decompress(response.read())
                if len(data) != SIZE:
                    raise ValueError(f"taille inattendue : {len(data)}")
                self.folder.mkdir(parents=True, exist_ok=True)
                part = path.with_suffix(".part")
                part.write_bytes(data)
                part.replace(path)
                logging.info("Relief %s téléchargé", name)
                return path
            except (OSError, ValueError, EOFError) as e:
                logging.warning("Relief %s indisponible : %s", name, e)
                self.failed[name] = time.monotonic()
                return None


def _tile(p: dict) -> tuple[int, int]:
    return math.floor(p["lat"]), math.floor(p["lon"])


def _height(f, lat: float, lon: float) -> float | None:
    """Bilinear interpolation. Rows go from north to south."""
    y = (math.floor(lat) + 1 - lat) * (SIDE - 1)
    x = (lon - math.floor(lon)) * (SIDE - 1)
    row, col = min(int(y), SIDE - 2), min(int(x), SIDE - 2)
    fy, fx = y - row, x - col
    cells = []
    for r in (row, row + 1):
        f.seek((r * SIDE + col) * 2)
        cells += struct.unpack(">hh", f.read(4))
    if VOID in cells:
        return None
    a, b, c, d = cells
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy


def _smooth(points: list[dict], heights: list[float | None]) -> list[float | None]:
    """Mean over SMOOTHING_M around each point, by distance ridden."""
    known = [(p["d"], h) for p, h in zip(points, heights) if h is not None and p["d"] is not None]
    result, low, high, total = [], 0, 0, 0.0
    for p, h in zip(points, heights):
        if h is None or p["d"] is None:
            result.append(None)
            continue
        while high < len(known) and known[high][0] <= p["d"] + SMOOTHING_M / 2:
            total += known[high][1]
            high += 1
        while known[low][0] < p["d"] - SMOOTHING_M / 2:
            total -= known[low][1]
            low += 1
        result.append(round(total / (high - low), 1))
    return result


def climb(heights: list[float | None]) -> tuple[int, int]:
    """Total ascent and descent, ignoring changes under MIN_CLIMB_M."""
    up = down = 0.0
    reference = None
    for h in heights:
        if h is None:
            continue
        if reference is None:
            reference = h
        elif h - reference >= MIN_CLIMB_M:
            up += h - reference
            reference = h
        elif reference - h >= MIN_CLIMB_M:
            down += reference - h
            reference = h
    return round(up), round(down)
