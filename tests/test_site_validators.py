"""Tests for scripts/validate_ui_contract.mjs and scripts/verify_live_site.mjs."""

from __future__ import annotations

import functools
import http.server
import subprocess
import threading
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
CONTRACT_SCRIPT = REPO_ROOT / "scripts" / "validate_ui_contract.mjs"
LIVE_SCRIPT = REPO_ROOT / "scripts" / "verify_live_site.mjs"

VALID_ASTRO_HTML = """<!DOCTYPE html>
<html lang="en" data-faserf-theme="auto">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <link rel="manifest" href="/site.webmanifest">
  <link rel="stylesheet" href="/assets/style.css">
  <script src="/assets/app.js" defer></script>
  <title>Test Page</title>
</head>
<body>
  <nav class="faserf-navbar">
    <button id="faserf-theme-toggle" class="faserf-theme-switch">Theme</button>
    <button id="faserf-lang-trigger" class="faserf-lang-trigger">EN</button>
    <div id="faserf-lang-menu" class="faserf-lang-menu"></div>
  </nav>
  <nav class="faserf-bottom-dock"></nav>
  <main><h1>Hello</h1><a href="/impressum.html">Impressum</a><a href="/go/sponsor">Sponsor</a></main>
  <footer>
    <a data-faserf-footer-repo href="https://github.com/FaserF/test">Repo</a>
    <a href="https://github.com/FaserF">Profile</a>
    <a href="/sponsor.html">Sponsor</a>
    <a href="https://github.com/FaserF/repo-template">Template</a>
    <span data-faserf-ai-notice>AI notice</span>
  </footer>
</body>
</html>
"""


def _write_valid_dist(dist: Path) -> None:
    (dist / "assets").mkdir(parents=True, exist_ok=True)
    (dist / "index.html").write_text(VALID_ASTRO_HTML, encoding="utf-8")
    (dist / "impressum.html").write_text(VALID_ASTRO_HTML, encoding="utf-8")
    (dist / "sponsor.html").write_text(VALID_ASTRO_HTML, encoding="utf-8")
    (dist / "site.webmanifest").write_text(
        '{"name":"Test","id":"/","start_url":"/","scope":"/"}', encoding="utf-8"
    )
    (dist / "assets" / "style.css").write_text(
        "body { color: black; }\n", encoding="utf-8"
    )
    (dist / "assets" / "app.js").write_text("console.log('ok');\n", encoding="utf-8")
    (dist / "_redirects").write_text(
        "/go/sponsor https://github.com/sponsors/FaserF 302\n", encoding="utf-8"
    )


def _run_node(script: Path, *args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["node", str(script), *args],
        capture_output=True,
        text=True,
        timeout=30,
        check=False,
    )


def test_validate_ui_contract_passes_valid_multipage_dist(tmp_path: Path) -> None:
    dist = tmp_path / "dist"
    _write_valid_dist(dist)
    res = _run_node(
        CONTRACT_SCRIPT,
        "--dist",
        str(dist),
        "--mode",
        "astro",
        "--all-pages",
        "--check-assets",
    )
    assert res.returncode == 0, res.stdout + res.stderr
    assert "PASS" in res.stdout


def test_validate_ui_contract_fails_on_missing_subpage_asset(tmp_path: Path) -> None:
    dist = tmp_path / "dist"
    _write_valid_dist(dist)
    broken = VALID_ASTRO_HTML.replace("/assets/style.css", "/assets/missing.css")
    (dist / "impressum.html").write_text(broken, encoding="utf-8")
    res = _run_node(
        CONTRACT_SCRIPT,
        "--dist",
        str(dist),
        "--mode",
        "astro",
        "--all-pages",
        "--check-assets",
    )
    assert res.returncode != 0
    assert "/assets/missing.css" in res.stderr


def test_validate_ui_contract_fails_on_broken_internal_link(tmp_path: Path) -> None:
    dist = tmp_path / "dist"
    _write_valid_dist(dist)
    broken = VALID_ASTRO_HTML.replace("/impressum.html", "/nonexistent.html")
    (dist / "index.html").write_text(broken, encoding="utf-8")
    res = _run_node(
        CONTRACT_SCRIPT,
        "--dist",
        str(dist),
        "--mode",
        "astro",
        "--all-pages",
        "--check-assets",
    )
    assert res.returncode != 0
    assert "/nonexistent.html" in res.stderr


def test_validate_ui_contract_fails_on_source_leak(tmp_path: Path) -> None:
    dist = tmp_path / "dist"
    _write_valid_dist(dist)
    (dist / "package.json").write_text('{"name":"leaked"}', encoding="utf-8")
    res = _run_node(CONTRACT_SCRIPT, "--dist", str(dist), "--mode", "astro")
    assert res.returncode != 0
    assert "package.json" in res.stderr


class _RedirectHandler(http.server.SimpleHTTPRequestHandler):
    def do_GET(self) -> None:
        if self.path == "/go/sponsor":
            self.send_response(302)
            self.send_header("Location", "https://github.com/sponsors/FaserF")
            self.end_headers()
            return
        super().do_GET()

    def log_message(self, format: str, *args: object) -> None:
        return


def _start_server(root: Path) -> tuple[http.server.ThreadingHTTPServer, str]:
    handler = functools.partial(_RedirectHandler, directory=str(root))
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    host, port = server.server_address
    return server, f"http://{host}:{port}"


def test_verify_live_site_passes_healthy_site(tmp_path: Path) -> None:
    dist = tmp_path / "dist"
    _write_valid_dist(dist)
    server, url = _start_server(dist)
    try:
        res = _run_node(
            LIVE_SCRIPT,
            "--url",
            url,
            "--dist",
            str(dist),
            "--check-redirects",
            "/go/sponsor=302",
            "--retries",
            "1",
        )
        assert res.returncode == 0, res.stdout + res.stderr
        assert "PASS" in res.stdout
    finally:
        server.shutdown()


def test_verify_live_site_fails_on_missing_impressum_and_asset(tmp_path: Path) -> None:
    dist = tmp_path / "dist"
    _write_valid_dist(dist)
    serve_dir = tmp_path / "serve"
    _write_valid_dist(serve_dir)
    (serve_dir / "impressum.html").unlink()
    (serve_dir / "assets" / "style.css").unlink()
    server, url = _start_server(serve_dir)
    try:
        res = _run_node(
            LIVE_SCRIPT, "--url", url, "--dist", str(dist), "--retries", "1"
        )
        assert res.returncode != 0
        assert "/impressum.html" in res.stderr
        assert "/assets/style.css" in res.stderr
    finally:
        server.shutdown()


def test_verify_live_site_fails_on_leaked_package_json(tmp_path: Path) -> None:
    dist = tmp_path / "dist"
    _write_valid_dist(dist)
    serve_dir = tmp_path / "serve"
    _write_valid_dist(serve_dir)
    (serve_dir / "package.json").write_text('{"name":"exposed"}', encoding="utf-8")
    server, url = _start_server(serve_dir)
    try:
        res = _run_node(
            LIVE_SCRIPT, "--url", url, "--dist", str(dist), "--retries", "1"
        )
        assert res.returncode != 0
        assert "/package.json" in res.stderr
    finally:
        server.shutdown()
