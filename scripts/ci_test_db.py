#!/usr/bin/env python3
"""Ephemeral pgvector PostgreSQL test database helper for CI runners and workflows."""

from __future__ import annotations

import argparse
import importlib.util
import os
import re
import socket
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlparse, urlunparse

__version__ = "12.6.10"

DEFAULT_IMAGE = "pgvector/pgvector:1.0.0-pg19-bookworm"
DEFAULT_DB = "ci"
DEFAULT_USER = "ci"
DEFAULT_PASSWORD = "ci"  # nosec B105 - synthetic ephemeral CI container credential
DEFAULT_PREFIX = "faserf-ci-pgvector"
_EXT_SQL = (
    "CREATE EXTENSION IF NOT EXISTS vector; CREATE EXTENSION IF NOT EXISTS pg_trgm;"
)
_PG_SCHEMES = (
    "postgres://",
    "postgresql://",
    "postgresql+asyncpg://",
    "postgresql+psycopg://",
    "postgresql+psycopg2://",
)
_REQ_RE = re.compile(r"^\s*pgvector(?:\[[^\]]+\])?(?:[<>=!~;\s]|$)", re.IGNORECASE)
_TOML_RE = re.compile(
    r"""["']pgvector(?:\[[^\]]+\])?(?:[<>=!~;\s'"]|$)""", re.IGNORECASE
)


@dataclass(frozen=True)
class DbConnectionInfo:
    """Connection URLs and lifecycle metadata for a CI PostgreSQL + pgvector instance."""

    database_url: str
    sync_database_url: str
    container_name: str
    started_container: bool


def is_postgres_url(url: str) -> bool:
    """Return True when the given URL uses a PostgreSQL scheme."""
    return url.strip().lower().startswith(_PG_SCHEMES)


def normalize_postgres_urls(url: str) -> tuple[str, str]:
    """Convert any PostgreSQL URL to (asyncpg URL, psycopg sync URL)."""
    parsed = urlparse(url.strip())
    path = parsed.path or f"/{DEFAULT_DB}"
    return (
        urlunparse(
            ("postgresql+asyncpg", parsed.netloc, path, parsed.params, parsed.query, "")
        ),
        urlunparse(
            ("postgresql+psycopg", parsed.netloc, path, parsed.params, parsed.query, "")
        ),
    )


def detect_pgvector_required(repo_root: Path | None = None) -> bool:
    """Detect pgvector usage from repo-config.yml or Python dependency manifests."""
    root = repo_root or Path(".")
    try:
        from scripts.repo_config import resolve_repo_config_path
    except ImportError:
        try:
            from repo_config import resolve_repo_config_path  # type: ignore[import-not-found,no-redef]
        except ImportError:
            def resolve_repo_config_path(r: Path) -> Path | None:
                for rel in (".github/repo-config.yml", ".github/hermes-repo.yml"):
                    cand = r / rel
                    if cand.is_file():
                        return cand
                return None

    cfg_path = resolve_repo_config_path(root)
    if cfg_path is not None:
        raw = cfg_path.read_text(encoding="utf-8-sig", errors="ignore")
        if importlib.util.find_spec("yaml") is not None:
            import yaml  # type: ignore[import-untyped]

            loaded = yaml.safe_load(raw)
            testing = loaded.get("testing") if isinstance(loaded, dict) else None
            if (
                isinstance(testing, dict)
                and str(testing.get("database") or "").strip().lower() == "pgvector"
            ):
                return True
        elif re.search(
            r"^\s*database\s*:\s*['\"]?pgvector['\"]?\s*$",
            raw,
            re.MULTILINE | re.IGNORECASE,
        ):
            return True

    for pattern in ("requirements*.txt", "backend/requirements*.txt"):
        for req_file in sorted(root.glob(pattern)):
            if req_file.is_file() and any(
                _REQ_RE.match(ln.split("#", 1)[0].strip())
                for ln in req_file.read_text(
                    encoding="utf-8-sig", errors="ignore"
                ).splitlines()
            ):
                return True

    return any(
        (root / rel).is_file()
        and bool(
            _TOML_RE.search(
                (root / rel).read_text(encoding="utf-8-sig", errors="ignore")
            )
        )
        for rel in ("pyproject.toml", "backend/pyproject.toml")
    )


def _pick_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return int(sock.getsockname()[1])


def _run(
    cmd: list[str], *, check: bool = True, capture: bool = False
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, check=check, capture_output=capture, text=True)


def _init_extensions_via_url(sync_url: str) -> None:
    dsn = sync_url.replace("postgresql+psycopg://", "postgresql://", 1)
    if importlib.util.find_spec("psycopg") is not None:
        import psycopg  # type: ignore[import-not-found]

        with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
            cur.execute(_EXT_SQL)
        return
    proc = _run(
        ["psql", dsn, "-v", "ON_ERROR_STOP=1", "-c", _EXT_SQL],
        check=False,
        capture=True,
    )
    if proc.returncode != 0:
        raise RuntimeError(
            f"Failed to initialize pgvector extensions: {proc.stderr.strip()}"
        )


def _wait_ready(
    container_name: str, user: str, database: str, timeout_sec: int
) -> None:
    deadline = time.monotonic() + timeout_sec
    last_err = "timeout"
    while time.monotonic() < deadline:
        proc = _run(
            [
                "docker",
                "exec",
                container_name,
                "pg_isready",
                "-U",
                user,
                "-d",
                database,
            ],
            check=False,
            capture=True,
        )
        if proc.returncode == 0:
            return
        last_err = (proc.stderr or proc.stdout).strip() or f"exit {proc.returncode}"
        time.sleep(1.0)
    raise RuntimeError(
        f"PostgreSQL container '{container_name}' not ready within {timeout_sec}s: {last_err}"
    )


def stop_container(container_name: str) -> None:
    """Force-remove a CI pgvector container if it exists."""
    if not container_name:
        return
    proc = _run(["docker", "rm", "-f", container_name], check=False, capture=True)
    if proc.returncode != 0 and "No such container" not in (proc.stderr or ""):
        print(
            f"::warning::Failed removing container {container_name}: {proc.stderr.strip()}",
            file=sys.stderr,
        )


def start_container(
    *,
    container_name: str,
    image: str = DEFAULT_IMAGE,
    user: str = DEFAULT_USER,
    password: str = DEFAULT_PASSWORD,
    database: str = DEFAULT_DB,
    port: int = 0,
    timeout_sec: int = 60,
) -> DbConnectionInfo:
    """Start an ephemeral pgvector Docker container on 127.0.0.1 and enable extensions."""
    host_port = port or _pick_free_port()
    stop_container(container_name)
    created = False
    try:
        _run(
            [
                "docker",
                "run",
                "-d",
                "--name",
                container_name,
                "-p",
                f"127.0.0.1:{host_port}:5432",
                "-e",
                f"POSTGRES_USER={user}",
                "-e",
                f"POSTGRES_PASSWORD={password}",
                "-e",
                f"POSTGRES_DB={database}",
                image,
            ]
        )
        created = True
        _wait_ready(container_name, user, database, timeout_sec)
        _run(
            [
                "docker",
                "exec",
                container_name,
                "psql",
                "-v",
                "ON_ERROR_STOP=1",
                "-U",
                user,
                "-d",
                database,
                "-c",
                _EXT_SQL,
            ]
        )
        async_url, sync_url = normalize_postgres_urls(
            f"postgresql://{user}:{password}@127.0.0.1:{host_port}/{database}"
        )
        return DbConnectionInfo(async_url, sync_url, container_name, True)
    except BaseException:
        if created:
            stop_container(container_name)
        raise


def ensure_pgvector(
    *,
    container_name: str | None = None,
    image: str = DEFAULT_IMAGE,
    timeout_sec: int = 60,
) -> DbConnectionInfo:
    """Attach to an existing PostgreSQL URL env var or start an ephemeral pgvector container."""
    existing = (
        os.environ.get("TEST_DATABASE_URL") or os.environ.get("DATABASE_URL") or ""
    ).strip()
    if existing and is_postgres_url(existing):
        async_url, sync_url = normalize_postgres_urls(existing)
        _init_extensions_via_url(sync_url)
        return DbConnectionInfo(async_url, sync_url, "", False)
    run_id = os.environ.get("GITHUB_RUN_ID") or str(os.getpid())
    return start_container(
        container_name=container_name or f"{DEFAULT_PREFIX}-{run_id}",
        image=image,
        timeout_sec=timeout_sec,
    )


def _write_kv_file(path_str: str, items: dict[str, str]) -> None:
    if path_str:
        with Path(path_str).open("a", encoding="utf-8") as fh:
            fh.writelines(f"{k}={v}\n" for k, v in items.items())


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Provision ephemeral pgvector PostgreSQL for CI."
    )
    sub = parser.add_subparsers(dest="command", required=True)
    for cmd_name in ("start", "ensure"):
        sp = sub.add_parser(cmd_name)
        sp.add_argument("--name", default="")
        sp.add_argument("--image", default=DEFAULT_IMAGE)
        sp.add_argument("--port", type=int, default=0)
        sp.add_argument("--timeout", type=int, default=60)
        sp.add_argument("--github-env", default="")
        sp.add_argument("--github-output", default="")
    stop_p = sub.add_parser("stop")
    stop_p.add_argument("--name", default="")
    sub.add_parser("detect")
    args = parser.parse_args(argv)

    if args.command == "detect":
        print("true" if detect_pgvector_required(Path(".")) else "false")
        return 0
    run_id = os.environ.get("GITHUB_RUN_ID") or str(os.getpid())
    if args.command == "stop":
        stop_container(args.name or f"{DEFAULT_PREFIX}-{run_id}")
        return 0
    info = (
        start_container(
            container_name=args.name or f"{DEFAULT_PREFIX}-{run_id}",
            image=args.image,
            port=args.port,
            timeout_sec=args.timeout,
        )
        if args.command == "start"
        else ensure_pgvector(
            container_name=args.name or None, image=args.image, timeout_sec=args.timeout
        )
    )
    outputs = {
        "DATABASE_URL": info.database_url,
        "SYNC_DATABASE_URL": info.sync_database_url,
        "PGVECTOR_CONTAINER": info.container_name,
        "PGVECTOR_STARTED": "true" if info.started_container else "false",
    }
    _write_kv_file(args.github_env, outputs)
    _write_kv_file(args.github_output, outputs)
    for key, value in outputs.items():
        print(f"{key}={value}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
