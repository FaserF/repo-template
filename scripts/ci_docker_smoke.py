#!/usr/bin/env python3
"""Centralized Docker tag computation and container runtime smoke test helper."""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

__version__ = "12.6.10"

SEMVER_RE = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)(?:-[0-9A-Za-z.-]+)?$")


def compute_image_tags(
    images: str,
    version: str,
    *,
    release_type: str = "",
    is_latest: bool = False,
    extra_tags: str = "",
) -> list[str]:
    """Compute canonical GHCR/Docker tags including semver major.minor."""
    clean_ver = (version or "").strip()
    if clean_ver.startswith("v") and SEMVER_RE.match(clean_ver):
        clean_ver = clean_ver[1:]
    semver = SEMVER_RE.match(clean_ver)
    tags: list[str] = []
    seen: set[str] = set()

    def _add(tag: str) -> None:
        t = tag.strip()
        if t and t not in seen:
            seen.add(t)
            tags.append(t)

    for raw_repo in (images or "").split(","):
        repo = raw_repo.strip()
        if not repo:
            continue
        if clean_ver:
            _add(f"{repo}:{clean_ver}")
        if semver and "-" not in clean_ver:
            _add(f"{repo}:{semver.group(1)}.{semver.group(2)}")
            _add(f"{repo}:{semver.group(1)}")
            _add(f"{repo}:v{semver.group(1)}")
        if release_type in ("stable", "beta"):
            _add(f"{repo}:{release_type}")
        if is_latest:
            _add(f"{repo}:latest")
    for raw_extra in (extra_tags or "").split(","):
        _add(raw_extra)
    return tags


def run_smoke_test(
    image: str,
    port: str,
    health_path: str = "/api/health",
    env_json: str = "{}",
    *,
    timeout_s: int = 45,
) -> int:
    """Boot container, verify HTTP health endpoint and SPA root HTML, then clean up."""
    cid = ""
    try:
        env_map = json.loads(env_json or "{}")
    except json.JSONDecodeError as exc:
        print(f"::error::Invalid smoke_env_json: {exc}", file=sys.stderr)
        return 1
    host_port = f"1{port}" if len(port) <= 4 else port
    cmd = ["docker", "run", "-d", "-p", f"127.0.0.1:{host_port}:{port}"]
    for k, v in env_map.items():
        cmd.extend(["-e", f"{k}={v}"])
    cmd.append(image)

    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
        if proc.returncode != 0 or not proc.stdout.strip():
            print(f"::error::docker run failed: {proc.stderr.strip()}", file=sys.stderr)
            return 1
        cid = proc.stdout.strip().splitlines()[-1]
        health_url = (
            health_path
            if health_path.startswith("http")
            else f"http://127.0.0.1:{host_port}/{health_path.lstrip('/')}"
        )
        deadline = time.time() + timeout_s
        ready = False
        while time.time() < deadline:
            try:
                with urllib.request.urlopen(health_url, timeout=4) as resp:
                    if 200 <= resp.status < 400:
                        body = resp.read().decode("utf-8", errors="replace")
                        print(f"Health OK ({resp.status}): {body[:300]}")
                        ready = True
                        break
            except (urllib.error.URLError, TimeoutError, OSError):
                time.sleep(1)
        if not ready:
            logs = subprocess.run(["docker", "logs", "--tail", "80", cid], capture_output=True, text=True, check=False)
            print(logs.stdout, logs.stderr, file=sys.stderr)
            print(f"::error::Container failed health smoke check at {health_url}", file=sys.stderr)
            return 1
        root_url = f"http://127.0.0.1:{host_port}/"
        try:
            with urllib.request.urlopen(root_url, timeout=5) as resp:
                html = resp.read().decode("utf-8", errors="replace")
                if "<!doctype html" not in html.lower():
                    print(f"::warning::Root response at {root_url} did not contain <!doctype html>")
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            print(f"::warning::Root probe failed at {root_url}: {exc}")
        return 0
    finally:
        if cid:
            subprocess.run(["docker", "rm", "-f", cid], capture_output=True, check=False)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_tags = sub.add_parser("tags")
    p_tags.add_argument("--images", required=True)
    p_tags.add_argument("--version", default="")
    p_tags.add_argument("--release-type", default="")
    p_tags.add_argument("--is-latest", action="store_true")
    p_tags.add_argument("--extra-tags", default="")
    p_tags.add_argument("--github-output", default=os.environ.get("GITHUB_OUTPUT", ""))

    p_smoke = sub.add_parser("smoke")
    p_smoke.add_argument("--image", required=True)
    p_smoke.add_argument("--port", required=True)
    p_smoke.add_argument("--health-path", default="/api/health")
    p_smoke.add_argument("--env-json", default="{}")
    p_smoke.add_argument("--timeout", type=int, default=45)

    args = parser.parse_args(argv)
    if args.cmd == "tags":
        tags = compute_image_tags(
            args.images,
            args.version,
            release_type=args.release_type,
            is_latest=args.is_latest,
            extra_tags=args.extra_tags,
        )
        joined = ",".join(tags)
        if args.github_output:
            with open(args.github_output, "a", encoding="utf-8") as fh:
                fh.write(f"tags={joined}\n")
                fh.write(f"version={args.version.lstrip('v')}\n")
        print(joined)
        return 0
    return run_smoke_test(
        args.image,
        args.port,
        args.health_path,
        args.env_json,
        timeout_s=args.timeout,
    )


if __name__ == "__main__":
    sys.exit(main())
