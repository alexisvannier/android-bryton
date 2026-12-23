# /// script
# requires-python = ">=3.10"
# ///
"""Rebuild the .fit files of a Bryton sync from Android logcat captures.

Usage: uv run extract_fit.py OUT_DIR LOG [LOG ...]   (logs in chronological order)
"""
import re, struct, sys
from datetime import datetime
from pathlib import Path

LINE = re.compile(r"^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}) ")
PKT = re.compile(r"onCharacteristicChanged1 data\.length = (\d+),.*?-> ([\d, ]+)$")
SIZE = re.compile(r"createFileWithByte: bytes size = (\d+)")
PATH = re.compile(r"createFileWithByte: .*?/fit/unsave/(\d+)\.fit")
TAB = [0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
       0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400]


def crc(data):
    c = 0
    for b in data:
        for n in (b & 15, b >> 4):
            c = (c >> 4) ^ TAB[c & 15] ^ TAB[n]
    return c


def fit_ok(d):
    return (len(d) > 14 and d[8:12] == b".FIT"
            and d[0] + struct.unpack_from("<I", d, 4)[0] + 2 == len(d) and crc(d) == 0)


def ride_name(d):
    """Name from the ride's own UTC creation time, in this computer's time zone.

    The device's file id is not reliable: it ignores daylight saving changes.
    """
    h = d[0]
    if d[h] & 0xC0 != 0x40 or d[h + 2] != 0 or d[h + 3:h + 5] != b"\0\0":
        raise ValueError("file_id message not found")
    pos = h + 6 + d[h + 5] * 3 + 1
    for i in range(d[h + 5]):
        num, length, _ = d[h + 6 + i * 3:h + 9 + i * 3]
        if num == 4:
            created = struct.unpack_from("<I", d, pos)[0] + 631065600
            return datetime.fromtimestamp(created).strftime("%Y-%m-%d_%H-%M-%S")
        pos += length
    raise ValueError("time_created not found")


def events(paths):
    """Yield log lines once, dropping the overlap between successive captures."""
    seen = set()
    for p in paths:
        current = set()
        for line in open(p, errors="replace"):
            line = line.rstrip()
            if LINE.match(line) and line not in seen:
                current.add(line)
                yield line
        seen |= current


def main(out, logs):
    out.mkdir(parents=True, exist_ok=True)
    blocks, buf, expected, total, size = [], b"", None, 0, None
    good = bad = 0
    for line in events(logs):
        if m := PKT.search(line):
            pkt = bytes(int(x) for x in m[2].replace(" ", "").strip(",").split(","))
            if len(pkt) != int(m[1]) or len(pkt) < 3:
                continue
            seq = pkt[0] << 8 | pkt[1]
            if seq == 0:
                total, buf, expected = pkt[2] << 8 | pkt[3], b"", 1
            elif seq == expected:
                buf += pkt[2:]
                expected += 1
                if seq == total:
                    blocks.append(buf)
                    expected = None
        elif m := SIZE.search(line):
            size = int(m[1])
        elif (m := PATH.search(line)) and size is not None:
            start = next((i for i, b in enumerate(blocks) if b[8:12] == b".FIT"), None)
            data = b"".join(blocks[start:]) if start is not None else b""
            if len(data) == size and fit_ok(data):
                name = ride_name(data)
                (out / f"{name}.fit").write_bytes(data)
                good += 1
                print(f"OK   {name}.fit (id {m[1]}) {size} octets")
            else:
                bad += 1
                print(f"ECHEC id {m[1]}: {len(data)}/{size} octets, paquet attendu {expected}/{total}")
            blocks, size = [], None
    print(f"{good} valides, {bad} en echec")


if __name__ == "__main__":
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    main(Path(sys.argv[1]), sys.argv[2:])
