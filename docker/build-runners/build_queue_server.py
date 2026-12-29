#!/usr/bin/env python3
"""Authenticated HTTP/JSON FIFO Build Queue Server for FaserF Build Runners."""

from __future__ import annotations

import hmac
import json
import mimetypes
import os
import re
import signal
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

from build_queue_worker import BuildQueueManager

_JOB_RE = re.compile(r"^/v1/jobs/([a-f0-9]{12})$")
_LOGS_RE = re.compile(r"^/v1/jobs/([a-f0-9]{12})/logs$")
_CANCEL_RE = re.compile(r"^/v1/jobs/([a-f0-9]{12})/cancel$")
_ART_RE = re.compile(r"^/v1/jobs/([a-f0-9]{12})/artifacts/([^/]+)$")
_MAX_BODY_BYTES = 8 * 1024 * 1024  # 8 MB (supports git diff patches)


def make_handler(manager: BuildQueueManager, token: str) -> type[BaseHTTPRequestHandler]:
    """Bind queue manager and auth token to a request handler class."""

    class QueueHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
            sys.stderr.write(f"[build-queue] {self.address_string()} - {format % args}\n")

        def _send_json(self, code: int, body: Any) -> None:
            raw = json.dumps(body, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def _send_text(self, code: int, text: str) -> None:
            raw = text.encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def _check_auth(self) -> bool:
            if not token:
                self._send_json(503, {"error": "BUILD_QUEUE_TOKEN not configured on server"})
                return False
            auth = self.headers.get("Authorization") or ""
            expected = f"Bearer {token}"
            if not hmac.compare_digest(auth.encode("utf-8"), expected.encode("utf-8")):
                self._send_json(401, {"error": "Unauthorized"})
                return False
            return True

        def _read_json(self) -> dict[str, Any] | None:
            try:
                length = int(self.headers.get("Content-Length") or "0")
            except ValueError:
                self._send_json(400, {"error": "Invalid Content-Length"})
                return None
            if length < 0 or length > _MAX_BODY_BYTES:
                self._send_json(413, {"error": "Payload too large"})
                return None
            raw = self.rfile.read(length) if length else b"{}"
            try:
                data = json.loads(raw.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError) as exc:
                self._send_json(400, {"error": f"Invalid JSON: {exc}"})
                return None
            if not isinstance(data, dict):
                self._send_json(400, {"error": "JSON body must be an object"})
                return None
            return data

        def do_GET(self) -> None:  # noqa: N802
            path = urlparse(self.path).path
            if path == "/health":
                self._send_json(200, manager.health_snapshot())
                return
            if not self._check_auth():
                return
            if path == "/v1/jobs":
                self._send_json(200, {"jobs": manager.list_jobs()})
                return
            if m := _JOB_RE.match(path):
                job = manager.get_job(m.group(1))
                if job is None:
                    self._send_json(404, {"error": "Job not found"})
                else:
                    self._send_json(200, job)
                return
            if m := _LOGS_RE.match(path):
                logs = manager.read_logs(m.group(1))
                if logs is None:
                    self._send_json(404, {"error": "Job not found"})
                else:
                    self._send_text(200, logs)
                return
            if m := _ART_RE.match(path):
                art = manager.resolve_artifact_path(m.group(1), m.group(2))
                if art is None:
                    self._send_json(404, {"error": "Artifact not found"})
                    return
                ctype = mimetypes.guess_type(art.name)[0] or "application/octet-stream"
                data = art.read_bytes()
                self.send_response(200)
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Disposition", f'attachment; filename="{Path(art.name).name}"')
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
            self._send_json(404, {"error": "Not found"})

        def do_POST(self) -> None:  # noqa: N802
            path = urlparse(self.path).path
            if not self._check_auth():
                return
            if path == "/v1/jobs":
                payload = self._read_json()
                if payload is None:
                    return
                try:
                    job = manager.submit(payload)
                except ValueError as exc:
                    self._send_json(400, {"error": str(exc)})
                    return
                self._send_json(202, manager.get_job(job.job_id, include_tail=False))
                return
            if m := _CANCEL_RE.match(path):
                job = manager.cancel(m.group(1))
                if job is None:
                    self._send_json(404, {"error": "Job not found"})
                else:
                    self._send_json(200, job)
                return
            self._send_json(404, {"error": "Not found"})

    return QueueHandler


def create_server(host: str, port: int, manager: BuildQueueManager, token: str) -> ThreadingHTTPServer:
    return ThreadingHTTPServer((host, port), make_handler(manager, token))


def main() -> int:
    host = os.environ.get("BUILD_QUEUE_HOST", "0.0.0.0")  # noqa: S104
    port = int(os.environ.get("BUILD_QUEUE_PORT", "8765"))
    token = os.environ.get("BUILD_QUEUE_TOKEN", "").strip()
    if not token:
        sys.stderr.write("[build-queue] WARNING: BUILD_QUEUE_TOKEN is empty; authenticated routes will return 503.\n")

    manager = BuildQueueManager()
    manager.start()
    server = create_server(host, port, manager, token)

    def _shutdown(_signum: int, _frame: Any) -> None:
        manager.stop()
        server.shutdown()

    signal.signal(signal.SIGTERM, _shutdown)
    signal.signal(signal.SIGINT, _shutdown)
    sys.stderr.write(f"[build-queue] Listening on {host}:{port} (concurrency: 1/type)\n")
    try:
        server.serve_forever()
    finally:
        manager.stop()
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
