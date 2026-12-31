#!/usr/bin/env python3
"""Check-command builders for preflight_gate.py (tiered pre-commit / pre-push)."""

from __future__ import annotations

import re
import shutil
import sys
import tomllib
from pathlib import Path
from typing import Any

__version__ = "12.7.4"

PRECOMMIT_CHECKS = frozenset(
    {
        "ruff-check",
        "ruff-format",
        "markdownlint",
        "docs-quality",
        "line-limit",
        "encoding",
        "private-data",
        "gitleaks",
        "python-hygiene",
        "kotlin-safety",
        "compose-hygiene",
        "dockerfile",
        "yamllint",
        "shellcheck",
        "json-toml",
        "actionlint",
    }
)
PREPUSH_DELTA_CHECKS = frozenset(
    {
        "ci-invariants",
        "repo-privacy",
        "plugin-schema",
        "ha-integration",
        "i18n",
        "ux-compliance",
        "mypy",
        "release-preflight",
    }
)


def _resolve_script(repo_root: Path, name: str) -> Path | None:
    sibling = Path(__file__).resolve().parent / name
    if sibling.is_file():
        return sibling
    local = repo_root / "scripts" / name
    return local if local.is_file() else None


def _check_enabled(checks: dict[str, Any], key: str, default: bool = True) -> bool:
    val = checks.get(key, "auto")
    return val if isinstance(val, bool) else default


def _has_mypy_config(repo_root: Path) -> bool:
    if (repo_root / "mypy.ini").is_file():
        return True
    pyproj = repo_root / "pyproject.toml"
    return pyproj.is_file() and "[tool.mypy" in pyproj.read_text(
        encoding="utf-8", errors="ignore"
    )


def _filter_mypy_excluded(repo_root: Path, py_files: list[str]) -> list[str]:
    """Filter paths matching [tool.mypy].exclude because CLI args bypass mypy excludes."""
    pyproj = repo_root / "pyproject.toml"
    if not pyproj.is_file():
        return py_files
    try:
        data = tomllib.loads(pyproj.read_text(encoding="utf-8", errors="ignore"))
    except (OSError, tomllib.TOMLDecodeError):
        return py_files
    raw = data.get("tool", {}).get("mypy", {}).get("exclude")
    patterns = [raw] if isinstance(raw, str) else raw if isinstance(raw, list) else []
    compiled: list[re.Pattern[str]] = []
    for pat in patterns:
        if not isinstance(pat, str) or not pat.strip():
            continue
        try:
            compiled.append(re.compile(pat))
        except re.error:
            continue
    if not compiled:
        return py_files
    return [
        f for f in py_files if not any(p.search(f.replace("\\", "/")) for p in compiled)
    ]


def _has_ruff_format_cfg(repo_root: Path) -> bool:
    if (repo_root / ".ruff.toml").is_file() or (repo_root / "ruff.toml").is_file():
        return True
    pyproj = repo_root / "pyproject.toml"
    return pyproj.is_file() and "[tool.ruff.format]" in pyproj.read_text(
        encoding="utf-8", errors="ignore"
    )


def _find_actionlint() -> str | None:
    found = shutil.which("actionlint")
    if found:
        return found
    cached = Path.home() / ".cache" / "actionlint" / "actionlint"
    return str(cached) if cached.is_file() else None


def build_checks(
    repo_root: Path,
    changed: list[str],
    *,
    run_all: bool,
    fix: bool,
    cfg: dict[str, Any],
    tier: str = "all",
    staged_only: bool = False,
    diff_base: str | None = None,
    has_version_tag: bool = False,
    skip_notes: list[str] | None = None,
    trailer_verified: bool = False,
) -> list[tuple[str, list[str]]]:
    """Assemble applicable parallel checks for the selected tier and changed paths."""
    checks_cfg = cfg.get("checks") if isinstance(cfg.get("checks"), dict) else {}
    tasks: list[tuple[str, list[str]]] = []
    notes = skip_notes if skip_notes is not None else []

    py_files = [f for f in changed if f.endswith(".py")]
    kt_files = [f for f in changed if f.endswith(".kt")]
    sh_files = [f for f in changed if f.endswith(".sh")]
    md_files = [f for f in changed if f.endswith(".md")]
    yml_files = [f for f in changed if f.endswith((".yml", ".yaml"))]
    wf_files = [f for f in yml_files if f.startswith(".github/workflows/")]
    jt_files = [f for f in changed if f.endswith((".json", ".toml"))]
    ha_hit = run_all or any(f.startswith("custom_components/") for f in changed)
    docker_files = [
        f
        for f in changed
        if Path(f).name == "Dockerfile" or Path(f).name.startswith("Dockerfile.")
    ]
    fe_files = [
        f
        for f in changed
        if f.endswith((".ts", ".tsx", ".js", ".jsx", ".mjs", ".css"))
        and any(seg in f.split("/") for seg in ("web", "frontend", "admin", "panel"))
    ]
    i18n_hit = run_all or any(
        "translations/" in f or f.endswith("strings.json") for f in changed
    )

    def _want(name: str) -> bool:
        if tier == "all":
            return True
        if tier == "pre-commit":
            return name in PRECOMMIT_CHECKS
        if tier == "pre-push":
            return (name in PREPUSH_DELTA_CHECKS) or (
                (not trailer_verified) and (name in PRECOMMIT_CHECKS)
            )
        return True

    def _add(name: str, cmd: list[str]) -> None:
        if _want(name):
            tasks.append((name, cmd))

    if (
        _check_enabled(checks_cfg, "ruff", bool(py_files or run_all))
        and (py_files or run_all)
        and _want("ruff-check")
    ):
        if shutil.which("ruff"):
            targets = ["."] if run_all else py_files
            rcmd = ["ruff", "check", "--select", "E,F,W,I,UP", "--ignore", "E501,C901"]
            if fix:
                rcmd.append("--fix")
            _add("ruff-check", rcmd + targets)
            if _has_ruff_format_cfg(repo_root) or fix:
                fcmd = ["ruff", "format"] + ([] if fix else ["--check"]) + targets
                _add("ruff-format", fcmd)
        else:
            notes.append("ruff-check: ruff missing")

    if (
        _check_enabled(checks_cfg, "markdownlint", bool(md_files or run_all))
        and (md_files or run_all)
        and _want("markdownlint")
    ):
        md_local = shutil.which("markdownlint-cli2")
        if md_local or shutil.which("npx"):
            md_bin = (
                [md_local] if md_local else ["npx", "--no-install", "markdownlint-cli2"]
            )
            if fix:
                md_bin.append("--fix")
            _add("markdownlint", md_bin + (["**/*.md"] if run_all else md_files))
        else:
            notes.append("markdownlint: markdownlint-cli2 missing")

    dq = _resolve_script(repo_root, "check_docs_quality.py")
    if (
        _check_enabled(checks_cfg, "docs_quality", bool(md_files or run_all))
        and (md_files or run_all)
        and dq
    ):
        dq_cmd = [sys.executable, str(dq), "--repo-root", str(repo_root)]
        _add("docs-quality", dq_cmd if run_all else dq_cmd + md_files)

    lim = _resolve_script(repo_root, "check_file_line_limit.py")
    if _check_enabled(checks_cfg, "line_limit", True) and lim and (changed or run_all):
        lcmd = [sys.executable, str(lim), "--repo-root", str(repo_root)]
        if not run_all:
            lcmd.extend(["--files", *changed])
        _add("line-limit", lcmd)

    priv = _resolve_script(repo_root, "check_private_data.py")
    if (
        _check_enabled(checks_cfg, "private_data", True)
        and priv
        and (changed or run_all)
    ):
        pcmd = [sys.executable, str(priv)]
        if run_all:
            pcmd.append("--all-files")
        elif staged_only:
            pcmd.append("--staged")
        elif diff_base:
            pcmd.extend(["--base", diff_base])
        _add("private-data", pcmd)

    gl_bin = shutil.which("gitleaks")
    if (
        _check_enabled(checks_cfg, "gitleaks", bool(changed or run_all))
        and (changed or run_all)
        and _want("gitleaks")
    ):
        if gl_bin:
            if staged_only:
                _add(
                    "gitleaks",
                    [gl_bin, "protect", "--staged", "--no-banner", "--redact"],
                )
            elif diff_base:
                _add(
                    "gitleaks",
                    [
                        gl_bin,
                        "detect",
                        "--no-banner",
                        "--redact",
                        f"--log-opts={diff_base}..HEAD",
                    ],
                )
            elif run_all:
                _add("gitleaks", [gl_bin, "detect", "--no-banner", "--redact"])
        else:
            notes.append("gitleaks: gitleaks missing")

    hyg = _resolve_script(repo_root, "check_python_hygiene.py")
    if (
        _check_enabled(checks_cfg, "python_hygiene", bool(py_files or run_all))
        and (py_files or run_all)
        and hyg
    ):
        hcmd = [sys.executable, str(hyg), "--repo-root", str(repo_root)]
        _add("python-hygiene", hcmd if run_all else hcmd + py_files)

    if _check_enabled(checks_cfg, "json_toml", bool(jt_files)) and jt_files:
        _add("json-toml", ["__internal_json_toml__", *jt_files])

    enc = _resolve_script(repo_root, "check_encoding.py")
    if _check_enabled(checks_cfg, "encoding", True) and enc and (changed or run_all):
        ecmd = [sys.executable, str(enc), "--root", str(repo_root)]
        if not run_all:
            ecmd.extend(["--files", *changed])
        _add("encoding", ecmd)

    kt = _resolve_script(repo_root, "check_kotlin_safety.py")
    if _check_enabled(checks_cfg, "kotlin_safety", bool(kt_files)) and kt_files and kt:
        _add("kotlin-safety", [sys.executable, str(kt), *kt_files])
    cmp_s = _resolve_script(repo_root, "check_compose_ui_hygiene.py")
    if (
        _check_enabled(checks_cfg, "compose_hygiene", bool(kt_files))
        and kt_files
        and cmp_s
    ):
        _add("compose-hygiene", [sys.executable, str(cmp_s), *kt_files])

    df = _resolve_script(repo_root, "check_dockerfile_hygiene.py")
    if (
        _check_enabled(checks_cfg, "dockerfile_hygiene", bool(docker_files or run_all))
        and (docker_files or run_all)
        and df
    ):
        dcmd = [sys.executable, str(df), "--repo-root", str(repo_root)]
        _add("dockerfile", dcmd if run_all else dcmd + docker_files)

    if (
        _check_enabled(checks_cfg, "yamllint", bool(yml_files))
        and yml_files
        and _want("yamllint")
    ):
        if shutil.which("yamllint"):
            _add(
                "yamllint",
                [
                    "yamllint",
                    "-d",
                    "{extends: default, rules: {line-length: disable, truthy: disable, document-start: disable, comments: disable, braces: {max-spaces-inside: 1}}}",
                    *yml_files,
                ],
            )
        else:
            notes.append("yamllint: yamllint missing")
    if (
        _check_enabled(checks_cfg, "shellcheck", bool(sh_files))
        and sh_files
        and _want("shellcheck")
    ):
        if shutil.which("shellcheck"):
            _add(
                "shellcheck",
                ["shellcheck", "--severity=warning", "--shell=bash", *sh_files],
            )
        else:
            notes.append("shellcheck: shellcheck missing")
    if (
        _check_enabled(checks_cfg, "actionlint", bool(wf_files))
        and wf_files
        and _want("actionlint")
    ):
        al_bin = _find_actionlint()
        if al_bin:
            _add(
                "actionlint",
                [
                    al_bin,
                    "-pyflakes=",
                    "-ignore",
                    "create-github-app-token",
                    *wf_files,
                ],
            )
        else:
            notes.append("actionlint: actionlint missing")

    ha_s = _resolve_script(repo_root, "check_ha_integration.py")
    if (
        _check_enabled(
            checks_cfg,
            "ha_integration",
            ha_hit and (repo_root / "custom_components").is_dir(),
        )
        and ha_hit
        and ha_s
    ):
        _add(
            "ha-integration",
            [sys.executable, str(ha_s), "--repo-root", str(repo_root)],
        )
    i18n_s = _resolve_script(repo_root, "check_i18n.py")
    if _check_enabled(checks_cfg, "i18n", i18n_hit) and i18n_hit and i18n_s:
        icmd = [sys.executable, str(i18n_s), "--repo-root", str(repo_root)]
        if not run_all and changed:
            icmd.extend(["--paths", *changed])
        _add("i18n", icmd)
    ux_s = _resolve_script(repo_root, "test_ux_compliance.mjs")
    if (
        _check_enabled(checks_cfg, "ux_compliance", bool(fe_files))
        and fe_files
        and ux_s
        and shutil.which("node")
    ):
        _add("ux-compliance", ["node", str(ux_s), "--dir", str(repo_root), "--strict"])
    has_mypy = _has_mypy_config(repo_root)
    mypy_files = _filter_mypy_excluded(repo_root, py_files) if has_mypy else []
    if (
        _check_enabled(checks_cfg, "mypy", has_mypy)
        and has_mypy
        and mypy_files
        and not run_all
        and _want("mypy")
    ):
        if shutil.which("mypy"):
            _add("mypy", ["mypy", "--ignore-missing-imports", *mypy_files])
        else:
            notes.append("mypy: mypy missing")
    if _check_enabled(checks_cfg, "ci_invariants", True):
        for label, sname in (
            ("ci-invariants", "check-ci-invariants.py"),
            ("repo-privacy", "check-privacy.py"),
            ("plugin-schema", "validate-plugins.py"),
        ):
            local_s = repo_root / "scripts" / sname
            if local_s.is_file():
                _add(label, [sys.executable, str(local_s)])
    if has_version_tag and _want("release-preflight"):
        rel_s = repo_root / "scripts" / "preflight.py"
        if rel_s.is_file():
            _add("release-preflight", [sys.executable, str(rel_s), "--release"])

    return tasks
