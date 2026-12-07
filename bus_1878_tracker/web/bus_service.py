"""1878 Highway Bus real-time data fetcher and parser for taiwanbus.tw."""

from __future__ import annotations

import json
import ssl
import threading
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass
from typing import Any

BASE_API_URL = "https://www.taiwanbus.tw/eBUSPage/Query/ws/getRData.ashx"
USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
)


@dataclass(frozen=True)
class RouteMeta:
    key: str
    code: str
    direction: str
    short_label: str
    title: str
    color: str
    is_weekend_only: bool = False


ROUTES_1878: tuple[RouteMeta, ...] = (
    RouteMeta(
        key="187801",
        code="1878",
        direction="去程",
        short_label="1878 去",
        title="1878 往宜蘭轉運站",
        color="#0EA5E9",
    ),
    RouteMeta(
        key="187802",
        code="1878",
        direction="返程",
        short_label="1878 返",
        title="1878 往圓山轉運站(玉門)",
        color="#F97316",
    ),
    RouteMeta(
        key="1878A1",
        code="1878A",
        direction="去程",
        short_label="1878A 去",
        title="1878A 往宜蘭轉運站 [假日]",
        color="#8B5CF6",
        is_weekend_only=True,
    ),
    RouteMeta(
        key="1878A2",
        code="1878A",
        direction="返程",
        short_label="1878A 返",
        title="1878A 往圓山轉運站 [假日]",
        color="#EC4899",
        is_weekend_only=True,
    ),
    RouteMeta(
        key="1878B1",
        code="1878B",
        direction="去程",
        short_label="1878B 去",
        title="1878B 南港→宜蘭轉運站",
        color="#10B981",
    ),
    RouteMeta(
        key="1878B2",
        code="1878B",
        direction="返程",
        short_label="1878B 返",
        title="1878B 宜蘭→南港轉運站",
        color="#14B8A6",
    ),
    RouteMeta(
        key="1878C1",
        code="1878C",
        direction="去程",
        short_label="1878C 去",
        title="1878C 南港→宜蘭 [假日]",
        color="#6366F1",
        is_weekend_only=True,
    ),
    RouteMeta(
        key="1878C2",
        code="1878C",
        direction="返程",
        short_label="1878C 返",
        title="1878C 宜蘭→南港 [假日]",
        color="#A855F7",
        is_weekend_only=True,
    ),
)

ROUTE_MAP: dict[str, RouteMeta] = {r.key: r for r in ROUTES_1878}

_SSL_CONTEXT = ssl.create_default_context()
_GEOMETRY_CACHE: dict[str, Any] = {"timestamp": 0.0, "data": None}
_GEOMETRY_LOCK = threading.Lock()
_GEOMETRY_TTL_SECONDS = 6 * 3600


def decode_polyline(encoded: str) -> list[list[float]]:
    """Decode a Google Encoded Polyline string into [[lat, lon], ...]."""
    points: list[list[float]] = []
    index = 0
    length = len(encoded)
    lat = 0
    lng = 0

    while index < length:
        for is_lng in (False, True):
            shift = 0
            result = 0
            while index < length:
                b = ord(encoded[index]) - 63
                index += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20:
                    break
            delta = ~(result >> 1) if (result & 1) else (result >> 1)
            if is_lng:
                lng += delta
            else:
                lat += delta
        points.append([round(lat / 1e5, 6), round(lng / 1e5, 6)])

    return points


def _fetch_json(data_type: int, key: str, timeout: int = 12) -> dict[str, Any]:
    url = f"{BASE_API_URL}?type={data_type}&key={key}"
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": USER_AGENT,
            "Referer": "https://www.taiwanbus.tw/eBUSPage/Query/QueryResult.aspx?rno=18780&lan=C",
        },
    )
    with urllib.request.urlopen(req, context=_SSL_CONTEXT, timeout=timeout) as resp:
        raw = resp.read().decode("utf-8", errors="replace")
    return json.loads(raw)


def _to_float(val: Any) -> float | None:
    if val is None or val == "":
        return None
    try:
        num = float(val)
        return num if num != 0.0 else None
    except (TypeError, ValueError):
        return None


def parse_route_status(meta: RouteMeta, payload: dict[str, Any]) -> dict[str, Any]:
    """Normalize getRData type=4 payload into stops, live buses, and summary status."""
    raw_rows = payload.get("data") or []
    raw_stops = payload.get("stop") or []
    raw_cars = payload.get("cars") or []
    dis_color_str = payload.get("disColor") or "3分,2分,1分,即將進站,進站中,動態發車"
    urgent_tokens = [tok.strip() for tok in dis_color_str.split(",") if tok.strip()]

    addr_by_sid = {
        str(s.get("sid", "")): s.get("addr", "")
        for s in raw_stops
        if s.get("sid") is not None
    }

    stops_by_idx: dict[str, dict[str, Any]] = {}
    stop_order: list[str] = []
    car_next_stop: dict[str, dict[str, Any]] = {}

    for row in raw_rows:
        idx_key = str(row.get("idx") or row.get("sequence") or len(stop_order) + 1)
        sid = str(row.get("sid") or "")
        ptime = str(row.get("ptime") or "").strip()
        car_plate = str(row.get("car") or "").strip()
        obu_id = str(row.get("obu_id") or "").strip()
        is_urgent = any(tok in ptime for tok in urgent_tokens) if ptime else False

        if idx_key not in stops_by_idx:
            stop_order.append(idx_key)
            stops_by_idx[idx_key] = {
                "seq": len(stop_order),
                "idx": idx_key,
                "sid": sid,
                "name": row.get("na", ""),
                "ename": row.get("ena", ""),
                "addr": addr_by_sid.get(sid, ""),
                "lat": _to_float(row.get("lat")),
                "lon": _to_float(row.get("lon")),
                "ptime": ptime,
                "is_urgent": is_urgent,
                "has_tra": str(row.get("haveTRA", "0")) == "1",
                "has_thsr": str(row.get("haveTHSR", "0")) == "1",
                "approaching_cars": [],
            }

        if car_plate:
            car_entry = {
                "car": car_plate,
                "obu_id": obu_id,
                "ptime": ptime,
                "is_accessible": str(row.get("t", "0")) == "1",
                "is_full": bool(row.get("f", False)),
                "is_urgent": is_urgent,
            }
            existing_cars = stops_by_idx[idx_key]["approaching_cars"]
            if not any(c["car"] == car_plate for c in existing_cars):
                existing_cars.append(car_entry)

            # First stop along the route sequence that lists this car is its next stop.
            car_lookup_key = obu_id or car_plate
            if car_lookup_key not in car_next_stop:
                car_next_stop[car_lookup_key] = {
                    "stop_name": row.get("na", ""),
                    "stop_seq": stops_by_idx[idx_key]["seq"],
                    "ptime": ptime,
                    "is_accessible": str(row.get("t", "0")) == "1",
                    "is_urgent": is_urgent,
                }

    stops = [stops_by_idx[k] for k in stop_order]

    # Merge GPS positions from payload["cars"] with fallback from stop rows.
    buses: list[dict[str, Any]] = []
    seen_bus_ids: set[str] = set()
    for c in raw_cars:
        car_plate = str(c.get("car") or "").strip()
        obu_id = str(c.get("obu_id") or "").strip()
        lat = _to_float(c.get("lat"))
        lon = _to_float(c.get("lon"))
        if lat is None or lon is None:
            continue
        lookup_key = obu_id or car_plate
        seen_bus_ids.add(lookup_key)
        next_info = car_next_stop.get(lookup_key) or car_next_stop.get(car_plate) or {}
        buses.append(
            {
                "car": car_plate,
                "obu_id": obu_id,
                "lat": lat,
                "lon": lon,
                "dir": str(c.get("dir") or ""),
                "is_full": bool(c.get("f", False)),
                "is_accessible": bool(next_info.get("is_accessible", False)),
                "next_stop": next_info.get("stop_name", ""),
                "next_stop_seq": next_info.get("stop_seq"),
                "eta": next_info.get("ptime", ""),
                "is_urgent": bool(next_info.get("is_urgent", False)),
                "route_key": meta.key,
                "route_code": meta.code,
                "short_label": meta.short_label,
                "route_title": meta.title,
                "color": meta.color,
            }
        )

    # Determine concise status summary for widget/overview cards.
    ptimes = [s["ptime"] for s in stops if s["ptime"]]
    is_unoperated = bool(ptimes) and all("未營運" in p for p in ptimes)
    next_departure = ""
    if not buses and not is_unoperated:
        for s in stops:
            if s["ptime"] and "未發車" not in s["ptime"] and "末班" not in s["ptime"]:
                next_departure = s["ptime"]
                break
        if not next_departure and ptimes:
            next_departure = ptimes[0]

    if buses:
        summary_state = "running"
        summary_text = f"{len(buses)} 輛行駛中"
    elif is_unoperated:
        summary_state = "unoperated"
        summary_text = "今日未營運"
    elif next_departure:
        summary_state = "scheduled"
        summary_text = next_departure
    else:
        summary_state = "idle"
        summary_text = "目前無班次"

    return {
        "key": meta.key,
        "code": meta.code,
        "direction": meta.direction,
        "short_label": meta.short_label,
        "title": meta.title,
        "color": meta.color,
        "is_weekend_only": meta.is_weekend_only,
        "server_time": payload.get("time", ""),
        "summary_state": summary_state,
        "summary_text": summary_text,
        "bus_count": len(buses),
        "buses": buses,
        "stops": stops,
    }


def fetch_route_status(meta: RouteMeta) -> dict[str, Any]:
    try:
        payload = _fetch_json(4, meta.key)
        result = parse_route_status(meta, payload)
        result["error"] = None
        return result
    except Exception as exc:  # noqa: BLE001
        return {
            "key": meta.key,
            "code": meta.code,
            "direction": meta.direction,
            "short_label": meta.short_label,
            "title": meta.title,
            "color": meta.color,
            "is_weekend_only": meta.is_weekend_only,
            "server_time": "",
            "summary_state": "error",
            "summary_text": "讀取失敗",
            "bus_count": 0,
            "buses": [],
            "stops": [],
            "error": str(exc),
        }


def fetch_all_statuses() -> dict[str, Any]:
    """Fetch real-time status for all 8 routes in the 1878 family concurrently."""
    results_by_key: dict[str, dict[str, Any]] = {}
    with ThreadPoolExecutor(max_workers=len(ROUTES_1878)) as pool:
        future_map = {pool.submit(fetch_route_status, meta): meta.key for meta in ROUTES_1878}
        for future in as_completed(future_map):
            key = future_map[future]
            results_by_key[key] = future.result()

    ordered_routes = [results_by_key[meta.key] for meta in ROUTES_1878]
    total_buses = sum(r["bus_count"] for r in ordered_routes)
    server_times = [r["server_time"] for r in ordered_routes if r.get("server_time")]

    return {
        "updated_at": server_times[0] if server_times else time.strftime("%H:%M:%S"),
        "fetched_epoch": int(time.time()),
        "total_buses": total_buses,
        "routes": ordered_routes,
    }


def parse_route_geometry(meta: RouteMeta, payload: dict[str, Any]) -> dict[str, Any]:
    data = payload.get("data") or {}
    lines = data.get("line") or []
    polylines = [
        decode_polyline(seg["li"])
        for seg in lines
        if isinstance(seg, dict) and seg.get("li")
    ]
    stops = []
    for i, s in enumerate(data.get("stop") or [], start=1):
        lat = _to_float(s.get("lat"))
        lon = _to_float(s.get("lon"))
        if lat is None or lon is None:
            continue
        stops.append(
            {
                "seq": i,
                "sid": str(s.get("sid", "")),
                "sidx": str(s.get("sidx", "")),
                "name": s.get("na", ""),
                "addr": s.get("addr", ""),
                "lat": lat,
                "lon": lon,
            }
        )
    return {
        "key": meta.key,
        "code": meta.code,
        "direction": meta.direction,
        "short_label": meta.short_label,
        "title": meta.title,
        "color": meta.color,
        "polylines": polylines,
        "stops": stops,
    }


def fetch_all_geometries(force_refresh: bool = False) -> dict[str, Any]:
    """Fetch and cache route polylines & stop coordinates for all 8 routes."""
    now = time.time()
    with _GEOMETRY_LOCK:
        cached = _GEOMETRY_CACHE.get("data")
        if (
            not force_refresh
            and cached is not None
            and (now - float(_GEOMETRY_CACHE["timestamp"])) < _GEOMETRY_TTL_SECONDS
        ):
            return cached

    def _load_one(meta: RouteMeta) -> dict[str, Any]:
        payload = _fetch_json(5, meta.key)
        return parse_route_geometry(meta, payload)

    geom_by_key: dict[str, dict[str, Any]] = {}
    with ThreadPoolExecutor(max_workers=len(ROUTES_1878)) as pool:
        future_map = {pool.submit(_load_one, meta): meta.key for meta in ROUTES_1878}
        for future in as_completed(future_map):
            key = future_map[future]
            try:
                geom_by_key[key] = future.result()
            except Exception as exc:  # noqa: BLE001
                meta = ROUTE_MAP[key]
                geom_by_key[key] = {
                    "key": meta.key,
                    "code": meta.code,
                    "direction": meta.direction,
                    "short_label": meta.short_label,
                    "title": meta.title,
                    "color": meta.color,
                    "polylines": [],
                    "stops": [],
                    "error": str(exc),
                }

    bundle = {
        "routes": [geom_by_key[meta.key] for meta in ROUTES_1878],
    }
    with _GEOMETRY_LOCK:
        _GEOMETRY_CACHE["timestamp"] = time.time()
        _GEOMETRY_CACHE["data"] = bundle
    return bundle
