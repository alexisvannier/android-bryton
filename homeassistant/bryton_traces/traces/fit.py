"""Reads rides from FIT files."""

import io

import fitdecode

DEGREES = 180 / 2**31


class InvalidFit(ValueError):
    pass


def read(data: bytes) -> tuple[dict, list[dict]]:
    """Returns the ride summary and its points."""
    points, session = [], None
    try:
        with fitdecode.FitReader(io.BytesIO(data), check_crc=fitdecode.CrcCheck.RAISE) as reader:
            for frame in reader:
                if not isinstance(frame, fitdecode.FitDataMessage):
                    continue
                if frame.name == "record":
                    points.append(_point(frame))
                elif frame.name == "session" and session is None:
                    session = frame
    except Exception as e:  # fitdecode raises many types on damaged files
        raise InvalidFit(f"fichier FIT illisible : {e}") from e
    points = [p for p in points if p["t"] is not None]
    if not points:
        raise InvalidFit("aucun point dans ce fichier")
    return _summary(session, points), points


def _get(frame, *names):
    for name in names:
        value = frame.get_value(name, fallback=None) if frame else None
        if value is not None:
            return value
    return None


def _point(frame) -> dict:
    time = _get(frame, "timestamp")
    lat, lon = _get(frame, "position_lat"), _get(frame, "position_long")
    speed = _get(frame, "enhanced_speed", "speed")
    located = lat is not None and lon is not None
    return {
        "t": int(time.timestamp()) if time else None,
        "lat": round(lat * DEGREES, 6) if located else None,
        "lon": round(lon * DEGREES, 6) if located else None,
        "d": _get(frame, "distance"),
        "v": round(speed * 3.6, 1) if speed is not None else None,
    }


def _summary(session, points: list[dict]) -> dict:
    start = _get(session, "start_time")
    start = int(start.timestamp()) if start else points[0]["t"]
    distance = _get(session, "total_distance")
    if distance is None:
        distance = max((p["d"] for p in points if p["d"] is not None), default=0)
    elapsed = _get(session, "total_elapsed_time")
    if elapsed is None:
        elapsed = points[-1]["t"] - start
    moving = _get(session, "total_moving_time", "total_timer_time") or elapsed
    average = _get(session, "enhanced_avg_speed", "avg_speed")
    top = _get(session, "enhanced_max_speed", "max_speed")
    return {
        "start": start,
        "distance": distance,
        "elapsed": elapsed,
        "moving": moving,
        "avg_speed": round(average * 3.6, 1) if average is not None else None,
        "max_speed": round(top * 3.6, 1) if top is not None else None,
        "calories": _get(session, "total_calories"),
    }
