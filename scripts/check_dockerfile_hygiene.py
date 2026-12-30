#!/usr/bin/env python3
"""Static hygiene guard for Dockerfiles.

Checks:
1. DOCKER_ARG_AFTER_FROM: ``FROM`` references ``$VAR`` / ``${VAR}`` not declared
   via ``ARG VAR`` before the first ``FROM`` (built-in BuildKit vars exempt).
2. DOCKER_COPY_MISSING_SRC: ``COPY`` (without ``--from=``) references a literal
   local source path that does not exist relative to ``--repo-root``.
3. DOCKER_UNKNOWN_STAGE: ``COPY --from=<stage>`` references a plain stage name
   not defined by an earlier ``FROM ... AS <stage>``.
"""

from __future__ import annotations

import argparse
import json
import pathlib
import re
import shlex
import sys
import tempfile

__version__ = "12.6.10"

BUILTIN_DOCKER_ARGS = frozenset(
    {
        "BUILDPLATFORM",
        "BUILDOS",
        "BUILDARCH",
        "BUILDVARIANT",
        "TARGETPLATFORM",
        "TARGETOS",
        "TARGETARCH",
        "TARGETVARIANT",
    }
)
GENERATED_PREFIXES = (
    "dist/",
    "build/",
    "target/",
    "out/",
    "node_modules/",
    ".next/",
    "coverage/",
)
VAR_REF_RE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)(?:[:+-][^}]*)?\}|\$([A-Za-z_][A-Za-z0-9_]*)")
FROM_RE = re.compile(r"^FROM\s+(?:--\S+\s+)*(\S+)(?:\s+[Aa][Ss]\s+([A-Za-z0-9_.-]+))?", re.IGNORECASE)
ARG_RE = re.compile(r"^ARG\s+([A-Za-z_][A-Za-z0-9_]*)", re.IGNORECASE)
COPY_RE = re.compile(r"^COPY\s+(.+)$", re.IGNORECASE)


def _join_continuations(raw: str) -> list[tuple[int, str]]:
    """Collapse backslash line continuations while preserving starting line numbers."""
    logical: list[tuple[int, str]] = []
    buf = ""
    start_ln = 0
    for idx, line in enumerate(raw.splitlines(), start=1):
        stripped = line.rstrip()
        if not buf:
            if not stripped.strip() or stripped.lstrip().startswith("#"):
                continue
            start_ln = idx
        if stripped.endswith("\\"):
            buf += stripped[:-1] + " "
        else:
            buf += stripped
            logical.append((start_ln, buf.strip()))
            buf = ""
    if buf:
        logical.append((start_ln, buf.strip()))
    return logical


def _parse_copy_tokens(arg_str: str) -> tuple[str | None, list[str]]:
    """Return (from_stage_or_image, sources) for a COPY instruction."""
    arg_str = arg_str.strip()
    if arg_str.startswith("["):
        try:
            arr = json.loads(arg_str)
            if isinstance(arr, list) and len(arr) >= 2:
                return None, [str(x) for x in arr[:-1]]
        except ValueError:
            return None, []
        return None, []
    try:
        tokens = shlex.split(arg_str)
    except ValueError:
        tokens = arg_str.split()
    from_ref: str | None = None
    paths: list[str] = []
    for tok in tokens:
        if tok.startswith("--from="):
            from_ref = tok.split("=", 1)[1].strip()
        elif tok.startswith("--"):
            continue
        else:
            paths.append(tok)
    if len(paths) < 2:
        return from_ref, []
    return from_ref, paths[:-1]


def _is_dynamic_or_generated(src: str) -> bool:
    norm = src.lstrip("./")
    if not norm or norm in (".", "./"):
        return True
    if any(ch in src for ch in ("*", "?", "$", "[")):
        return True
    return norm.startswith(GENERATED_PREFIXES) or norm.rstrip("/") in {
        p.rstrip("/") for p in GENERATED_PREFIXES
    }


def scan_dockerfile(path: pathlib.Path, repo_root: pathlib.Path) -> list[str]:
    """Validate one Dockerfile against ARG/COPY/stage hygiene rules."""
    try:
        raw = path.read_text(encoding="utf-8", errors="replace")
    except OSError as exc:
        return [f"{path}:1: [DOCKER_READ_ERROR] {exc}"]

    errors: list[str] = []
    global_args: set[str] = set()
    stages: set[str] = set()
    seen_from = False

    for ln, instr in _join_continuations(raw):
        fm = FROM_RE.match(instr)
        if fm:
            image, stage = fm.group(1), fm.group(2)
            for vm in VAR_REF_RE.finditer(image):
                var = vm.group(1) or vm.group(2)
                if var not in BUILTIN_DOCKER_ARGS and var not in global_args:
                    errors.append(
                        f"{path}:{ln}: [DOCKER_ARG_AFTER_FROM] FROM references '${{{var}}}' without a global ARG {var} before the first FROM"
                    )
            if stage:
                stages.add(stage.lower())
            seen_from = True
            continue

        am = ARG_RE.match(instr)
        if am and not seen_from:
            global_args.add(am.group(1))
            continue

        cm = COPY_RE.match(instr)
        if cm:
            from_ref, sources = _parse_copy_tokens(cm.group(1))
            if from_ref is not None:
                # External image refs contain '/', ':', or '@'; numeric indexes reference prior stage number.
                if (
                    from_ref
                    and not from_ref.isdigit()
                    and not any(c in from_ref for c in ("/", ":", "@", "$"))
                    and from_ref.lower() not in stages
                ):
                    errors.append(
                        f"{path}:{ln}: [DOCKER_UNKNOWN_STAGE] COPY --from={from_ref} references undefined stage (known: {sorted(stages)})"
                    )
                continue
            for src in sources:
                if _is_dynamic_or_generated(src):
                    continue
                rel = src.lstrip("./")
                if not (repo_root / rel).exists() and not (path.parent / rel).exists():
                    errors.append(
                        f"{path}:{ln}: [DOCKER_COPY_MISSING_SRC] COPY source '{src}' does not exist under {repo_root} or {path.parent}"
                    )
    return errors


def _iter_dockerfiles(paths: list[pathlib.Path], repo_root: pathlib.Path) -> list[pathlib.Path]:
    found: list[pathlib.Path] = []
    targets = paths or [repo_root]
    for target in targets:
        if target.is_file():
            found.append(target)
            continue
        if not target.is_dir():
            continue
        for candidate in sorted(target.rglob("Dockerfile*")):
            if not candidate.is_file():
                continue
            if any(p in {".git", "node_modules", "dist", "build"} for p in candidate.parts):
                continue
            if candidate.name == "Dockerfile" or candidate.name.startswith("Dockerfile."):
                found.append(candidate)
    return found


def self_test() -> int:
    with tempfile.TemporaryDirectory() as td:
        root = pathlib.Path(td)
        (root / "app.py").write_text("print('ok')\n", encoding="utf-8")
        (root / "server").mkdir()
        (root / "server" / "catalog.json").write_text("{}\n", encoding="utf-8")

        bad = root / "Dockerfile.bad"
        bad.write_text(
            "FROM python:${PY_VER}-slim AS base\n"
            "ARG PY_VER=3.14\n"
            "COPY missing.json /app/\n"
            "COPY --from=ghost /out /app/\n",
            encoding="utf-8",
        )
        errs = scan_dockerfile(bad, root)
        assert any("DOCKER_ARG_AFTER_FROM" in e for e in errs), errs
        assert any("DOCKER_COPY_MISSING_SRC" in e for e in errs), errs
        assert any("DOCKER_UNKNOWN_STAGE" in e for e in errs), errs

        good = root / "Dockerfile.good"
        good.write_text(
            "ARG PY_VER=3.14\n"
            "FROM --platform=$BUILDPLATFORM node:24-slim AS web\n"
            "COPY server/catalog.json /web/catalog.json\n"
            "FROM python:${PY_VER}-slim\n"
            "COPY --from=web /web /app/web\n"
            "COPY app.py dist/ /app/\n",
            encoding="utf-8",
        )
        assert not scan_dockerfile(good, root), scan_dockerfile(good, root)
    print("check_dockerfile_hygiene.py self-test OK")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Validate Dockerfile hygiene invariants.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("paths", nargs="*")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()

    repo_root = pathlib.Path(args.repo_root).resolve()
    files = _iter_dockerfiles([pathlib.Path(p) for p in args.paths], repo_root)
    all_errors: list[str] = []
    for df in files:
        all_errors.extend(scan_dockerfile(df, repo_root))
    if all_errors:
        for err in all_errors:
            print(err, file=sys.stderr)
        print(
            f"check_dockerfile_hygiene.py: FAILED ({len(all_errors)} issue(s) across {len(files)} file(s))",
            file=sys.stderr,
        )
        return 1
    print(f"check_dockerfile_hygiene.py: OK ({len(files)} Dockerfile(s) scanned, 0 issues)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
