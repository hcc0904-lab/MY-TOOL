"""Lightweight local/LAN web server & PWA host for the 1878 Bus Real-Time Map."""

from __future__ import annotations

import argparse
import json
import mimetypes
import socket
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse

from bus_service import fetch_all_geometries, fetch_all_statuses

STATIC_DIR = Path(__file__).resolve().parent / "static"


def _get_lan_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))
            return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"


class Bus1878Handler(BaseHTTPRequestHandler):
    """Serves static PWA assets and JSON endpoints for live 1878 bus tracking."""

    server_version = "Bus1878Tracker/1.0"

    def do_GET(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        path = parsed.path

        if path == "/api/status":
            self._send_json(fetch_all_statuses())
            return

        if path == "/api/geometry":
            force = parsed.query == "refresh=1"
            self._send_json(fetch_all_geometries(force_refresh=force))
            return

        if path == "/api/health":
            self._send_json({"ok": True})
            return

        rel = "index.html" if path in ("", "/") else path.lstrip("/")
        target = (STATIC_DIR / rel).resolve()
        if not str(target).startswith(str(STATIC_DIR.resolve())) or not target.is_file():
            self.send_error(HTTPStatus.NOT_FOUND, "Not Found")
            return

        content_type, _ = mimetypes.guess_type(str(target))
        if target.suffix == ".svg":
            content_type = "image/svg+xml"
        elif target.suffix == ".webmanifest" or target.name == "manifest.json":
            content_type = "application/manifest+json"
        elif target.suffix == ".js":
            content_type = "application/javascript; charset=utf-8"
        elif not content_type:
            content_type = "application/octet-stream"
        elif content_type.startswith("text/"):
            content_type = f"{content_type}; charset=utf-8"

        data = target.read_bytes()
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        self.wfile.write(data)

    def _send_json(self, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt: str, *args: object) -> None:
        # Keep console output concise.
        print(f"[{self.log_date_time_string()}] {fmt % args}")


def main() -> None:
    parser = argparse.ArgumentParser(description="1878 Bus Live Map & Widget Web Server")
    parser.add_argument("--host", default="0.0.0.0", help="Bind host (default: 0.0.0.0)")
    parser.add_argument("--port", type=int, default=8780, help="Bind port (default: 8780)")
    args = parser.parse_args()

    httpd = ThreadingHTTPServer((args.host, args.port), Bus1878Handler)
    lan_ip = _get_lan_ip()
    print("=" * 60)
    print(" 1878 國光客運全路線即時地圖 Web / PWA 伺服器已啟動")
    print(f" 本機開啟: http://127.0.0.1:{args.port}")
    print(f" 手機連線 (同 Wi-Fi): http://{lan_ip}:{args.port}")
    print(" 按 Ctrl+C 可結束伺服器")
    print("=" * 60)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\n伺服器已停止。")
    finally:
        httpd.server_close()


if __name__ == "__main__":
    main()
