"""Rides in a SQLite database. The original FIT file is kept with each ride."""

import hashlib
import sqlite3
from contextlib import closing
from pathlib import Path

from . import fit

COLUMNS = ("start", "distance", "elapsed", "moving", "avg_speed", "max_speed", "calories")


class Store:
    def __init__(self, path: Path):
        self.path = path
        with closing(self._open()) as db, db:
            db.execute(
                """CREATE TABLE IF NOT EXISTS rides (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    sha256 TEXT NOT NULL UNIQUE,
                    start INTEGER NOT NULL,
                    distance REAL NOT NULL,
                    elapsed REAL NOT NULL,
                    moving REAL NOT NULL,
                    avg_speed REAL,
                    max_speed REAL,
                    calories INTEGER,
                    fit BLOB NOT NULL
                )"""
            )

    def _open(self) -> sqlite3.Connection:
        db = sqlite3.connect(self.path, timeout=10)
        db.row_factory = sqlite3.Row
        db.execute("PRAGMA secure_delete = ON")  # a deleted ride leaves no GPS data behind
        return db

    def add(self, data: bytes) -> bool:
        """Returns False if this ride is already stored. Raises InvalidFit."""
        summary, _ = fit.read(data)
        with closing(self._open()) as db, db:
            cursor = db.execute(
                f"INSERT OR IGNORE INTO rides (sha256, fit, {', '.join(COLUMNS)}) VALUES (?, ?{', ?' * len(COLUMNS)})",
                (hashlib.sha256(data).hexdigest(), data, *(summary[c] for c in COLUMNS)),
            )
            return cursor.rowcount == 1

    def all(self) -> list[dict]:
        with closing(self._open()) as db:
            return [dict(r) for r in db.execute(f"SELECT id, {', '.join(COLUMNS)} FROM rides ORDER BY start DESC")]

    def get(self, ride_id: int) -> tuple[dict, bytes] | None:
        with closing(self._open()) as db:
            row = db.execute(f"SELECT id, {', '.join(COLUMNS)}, fit FROM rides WHERE id = ?", (ride_id,)).fetchone()
        if row is None:
            return None
        ride = dict(row)
        return ride, ride.pop("fit")

    def delete(self, ride_id: int) -> bool:
        with closing(self._open()) as db, db:
            return db.execute("DELETE FROM rides WHERE id = ?", (ride_id,)).rowcount == 1
