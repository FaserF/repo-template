#!/usr/bin/env python3
"""Universal FaserF 11-Archetype Capability & 3-Tier CI Matrix Detector."""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path
from typing import Any

try:
    import yaml  # type: ignore[import-untyped]
except ImportError:
    yaml = None

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

try:
    from ci_matrix_capabilities import build_extended_outputs
    from ci_matrix_paths import (
        FRONTEND_CANDIDATES,
        _classify_ui_mode,
        _compute_changed_domains,
        _git_changed_files,
        _has_glob,
        _has_shell_scripts,
        _is_flutter_pubspec,
        discover_frontends,
    )
except ImportError:
    if __package__:
        from scripts.ci_matrix_capabilities import build_extended_outputs  # type: ignore[import-not-found,no-redef]
        from scripts.ci_matrix_paths import (  # type: ignore[import-not-found,no-redef]
            FRONTEND_CANDIDATES,
            _classify_ui_mode,
            _compute_changed_domains,
            _git_changed_files,
            _has_glob,
            _has_shell_scripts,
            _is_flutter_pubspec,
            discover_frontends,
        )
    else:
        import urllib.request

        _ref = os.environ.get("TPL_REF") or "v11"
        for _mod in ("ci_matrix_capabilities.py", "ci_matrix_paths.py"):
            _dest = _HERE / _mod
            if not _dest.is_file():
                urllib.request.urlretrieve(
                    f"https://raw.githubusercontent.com/FaserF/repo-template/{_ref}/scripts/{_mod}",
                    _dest,
                )
        from ci_matrix_capabilities import build_extended_outputs
        from ci_matrix_paths import (
            FRONTEND_CANDIDATES,
            _classify_ui_mode,
            _compute_changed_domains,
            _git_changed_files,
            _has_glob,
            _has_shell_scripts,
            _is_flutter_pubspec,
            discover_frontends,
        )

__version__ = "12.6.10"

__all__ = [
    "FRONTEND_CANDIDATES",
    "KNOWN_ARCHETYPES",
    "_classify_ui_mode",
    "_compute_changed_domains",
    "_git_changed_files",
    "detect_archetype",
    "detect_matrix",
    "discover_frontends",
    "load_repo_config",
    "main",
    "resolve_tier",
]

KNOWN_ARCHETYPES = frozenset(
    {
        "ha-integration",
        "ha-addon",
        "docker-stack",
        "docker",
        "python",
        "go",
        "jellyfin-plugin",
        "dotnet",
        "flutter",
        "android",
        "node",
        "astro",
        "web",
        "php",
        "docs",
        "config",
        "ha-config",
        "generic",
    }
)
DOCS_ONLY_SUFFIXES = (".md", ".mdx", ".rst", ".txt")
DOCS_ONLY_PREFIXES = (
    "docs/",
    ".github/ISSUE_TEMPLATE/",
    ".github/PULL_REQUEST_TEMPLATE",
)


def load_repo_config(repo_root: Path) -> dict[str, Any]:
    """Load `.github/repo-config.yml` or legacy `.github/hermes-repo.yml`."""
    try:
        from scripts.repo_config import load_repo_config as _load_cfg
    except ImportError:
        from repo_config import load_repo_config as _load_cfg  # type: ignore[import-not-found,no-redef]

    return _load_cfg(repo_root)


def detect_archetype(repo_root: Path, cfg: dict[str, Any], hint_type: str = "") -> str:
    """Resolve one canonical FaserF archetype (honoring repo-config.yml first)."""
    cfg_type = str(cfg.get("type") or "").strip().lower()
    if cfg_type in KNOWN_ARCHETYPES and cfg_type != "generic":
        return "jellyfin-plugin" if cfg_type == "dotnet" else cfg_type
    if (
        hint_type
        and hint_type.lower() in KNOWN_ARCHETYPES
        and hint_type.lower() != "generic"
    ):
        return "jellyfin-plugin" if hint_type.lower() == "dotnet" else hint_type.lower()
    if (repo_root / "custom_components").is_dir():
        return "ha-integration"
    if (repo_root / "build.yaml").is_file() or (
        repo_root / "repository.yaml"
    ).is_file():
        return "ha-addon"
    if _is_flutter_pubspec(repo_root / "pubspec.yaml"):
        return "flutter"
    if (
        _has_glob(repo_root, "*.sln")
        or _has_glob(repo_root, "*.csproj")
        or _has_glob(repo_root, "*/*.csproj")
    ):
        return "jellyfin-plugin"
    if (repo_root / "go.mod").is_file():
        return "go"
    if (repo_root / "composer.json").is_file() or _has_glob(repo_root, "*.php"):
        return "php"
    if (repo_root / "Dockerfile").is_file() and (
        (repo_root / "compose.yaml").is_file()
        or (repo_root / "docker-compose.yml").is_file()
    ):
        return "docker-stack"
    if any(
        (repo_root / m).is_file()
        for m in (
            "pyproject.toml",
            "setup.py",
            "requirements.txt",
            "requirements_test.txt",
        )
    ):
        return "python"
    if (repo_root / "package.json").is_file() or (
        repo_root / "astro.config.mjs"
    ).is_file():
        return "node"
    if (repo_root / "mkdocs.yml").is_file():
        return "docs"
    if (repo_root / "configuration.yaml").is_file():
        return "ha-config"
    if repo_root.name.lower() in {"homeassistant", "faserf"}:
        return "config"
    return "generic"


def _is_patch_ref_or_bump(bump_level: str, ref: str) -> bool:
    bump = (bump_level or "").strip().lower()
    if bump in {"patch", "hotfix"}:
        return True
    if bump in {"major", "minor"}:
        return False
    tag = ref.removeprefix("refs/tags/").strip()
    m = re.match(r"^v?(\d+)\.(\d+)\.(\d+)$", tag)
    return int(m.group(3)) > 0 if m else False


def resolve_tier(
    requested: str,
    event_name: str,
    ref: str,
    is_draft: bool,
    labels: list[str],
    changed_files: list[str],
    *,
    is_private: bool = False,
    is_prerelease: bool = False,
    bump_level: str = "",
) -> str:
    """Determine CI execution tier: short, normal, or full."""
    req = (requested or "auto").strip().lower()
    if req in {"short", "normal", "full"}:
        return req
    label_set = {lbl.strip().lower() for lbl in labels if lbl.strip()}
    if "full-ci" in label_set or event_name == "schedule":
        return "full"
    tag = ref.removeprefix("refs/tags/").strip()
    if event_name == "release" or ref.startswith("refs/tags/"):
        if (
            is_prerelease
            or re.search(r"-(alpha|beta|rc|dev|nightly)", tag)
            or re.search(r"[0-9](a|b|rc)[0-9]+$", tag)
        ):
            return "short"
        if is_private and _is_patch_ref_or_bump(bump_level, ref):
            return "normal"
        return "full"
    if is_draft:
        return "short"
    if changed_files and all(
        f.lower().endswith(DOCS_ONLY_SUFFIXES)
        or f.startswith(DOCS_ONLY_PREFIXES)
        or f == "LICENSE"
        for f in changed_files
    ):
        return "short"
    return "normal"


def detect_matrix(
    repo_root: Path,
    *,
    hint_type: str = "",
    requested_tier: str = "auto",
    event_name: str = "push",
    ref: str = "",
    is_draft: bool = False,
    labels: list[str] | None = None,
    changed_files: list[str] | None = None,
    is_private: bool = False,
    is_prerelease: bool = False,
    bump_level: str = "",
) -> dict[str, Any]:
    """Compute the full capability and tier matrix for a repository."""
    cfg = load_repo_config(repo_root)
    archetype = detect_archetype(repo_root, cfg, hint_type=hint_type)
    frontends = discover_frontends(repo_root, cfg)
    files = changed_files or []
    tier = resolve_tier(
        requested_tier,
        event_name,
        ref,
        is_draft,
        labels or [],
        files,
        is_private=is_private,
        is_prerelease=is_prerelease,
        bump_level=bump_level,
    )

    is_ha = (repo_root / "custom_components").is_dir() or archetype == "ha-integration"
    is_addon = (
        (repo_root / "build.yaml").is_file()
        or (repo_root / "repository.yaml").is_file()
        or archetype == "ha-addon"
    )
    is_python = (
        is_ha
        or (
            archetype in {"python", "docker-stack"}
            and any(
                (repo_root / p).exists()
                for p in (
                    "pyproject.toml",
                    "requirements.txt",
                    "requirements_test.txt",
                    "app",
                    "backend",
                    "server",
                )
            )
        )
        or _has_glob(repo_root, "*.py")
        or any(
            (repo_root / p).is_file()
            for p in (
                "pyproject.toml",
                "requirements_test.txt",
                "requirements.txt",
                "backend/requirements.txt",
                "server/requirements.txt",
            )
        )
        or any((repo_root / p).is_dir() for p in ("backend/tests", "server/tests"))
    )
    is_go = (
        (repo_root / "go.mod").is_file()
        or _has_glob(repo_root, "go/*/go.mod")
        or _has_glob(repo_root, "*/go.mod")
        or archetype == "go"
    )
    is_dotnet = (
        _has_glob(repo_root, "*.sln")
        or _has_glob(repo_root, "*.csproj")
        or _has_glob(repo_root, "*/*.csproj")
        or archetype in {"jellyfin-plugin", "dotnet"}
    )
    is_flutter = (
        _is_flutter_pubspec(repo_root / "pubspec.yaml") or archetype == "flutter"
    )
    is_php = (
        (repo_root / "composer.json").is_file()
        or _has_glob(repo_root, "*.php")
        or archetype == "php"
    )
    is_node = bool(frontends) or archetype in {"node", "astro"}
    is_docker = any(
        (repo_root / p).is_file()
        for p in ("Dockerfile", "compose.yaml", "docker-compose.yml")
    )
    is_shell = _has_shell_scripts(repo_root)
    is_docs = (repo_root / "mkdocs.yml").is_file() or archetype == "docs"
    has_pwa = any(fe["has_pwa"] for fe in frontends)

    caps = {
        "is_ha": is_ha,
        "is_addon": is_addon,
        "is_python": is_python,
        "is_go": is_go,
        "is_dotnet": is_dotnet,
        "is_flutter": is_flutter,
        "is_php": is_php,
        "is_node": is_node,
        "is_docker": is_docker,
        "is_shell": is_shell,
        "is_docs": is_docs,
        "is_config_only": archetype == "config"
        or not any(
            (
                is_ha,
                is_addon,
                is_python,
                is_go,
                is_dotnet,
                is_flutter,
                is_php,
                is_node,
                is_docker,
            )
        ),
        "has_pwa": has_pwa,
    }
    changed = _compute_changed_domains(files, tier, caps)
    raw_testing = cfg.get("testing")
    testing: dict[str, Any] = raw_testing if isinstance(raw_testing, dict) else {}
    ext = build_extended_outputs(
        repo_root,
        cfg,
        archetype=archetype,
        caps=caps,
        frontends=frontends,
        testing=testing,
    )
    return {
        "archetype": archetype,
        "tier": tier,
        **caps,
        "ha_domain": ext["ha_domain"],
        "has_ha_panel": ext["has_ha_panel"],
        "has_jellyfin_plugin": ext["has_jellyfin_plugin"],
        "e2e_strategy": ext["e2e_strategy"],
        "heavy_job_hint": ext["heavy_job_hint"],
        "deploy_komodo_stack_id": ext["deploy_komodo_stack_id"],
        "frontend_dirs": frontends,
        "changed_backend": changed["backend"],
        "changed_frontend": changed["frontend"],
        "changed_infra": changed["infra"],
        "changed_shell": changed["shell"],
        "has_alembic": any(
            (repo_root / p).is_file()
            for p in ("alembic.ini", "backend/alembic.ini", "server/alembic.ini")
        ),
        "testing": {
            "short_cmd": str(testing.get("short_cmd") or ""),
            "normal_cmd": str(testing.get("normal_cmd") or ""),
            "full_cmd": str(testing.get("full_cmd") or ""),
            "api_health_url": str(testing.get("api_health_url") or ""),
            "e2e_start_cmd": str(testing.get("e2e_start_cmd") or ""),
            "e2e_routes": str(testing.get("e2e_routes") or "/"),
            "e2e_on_pr": bool(testing.get("e2e_on_pr", False)),
            "pwa_check": bool(testing.get("pwa_check", has_pwa)),
            "ux_compliance": bool(testing.get("ux_compliance", True)),
            **ext["testing_ext"],
        },
    }


def _fmt_gh_val(val: Any) -> str:
    return "true" if val is True else "false" if val is False else str(val)


def _write_github_output(output_path: Path, data: dict[str, Any]) -> None:
    lines = [
        f"{k}={_fmt_gh_val(v)}"
        for k, v in data.items()
        if k not in {"frontend_dirs", "testing"}
    ]
    lines.append(
        f"frontend_dirs={json.dumps(data['frontend_dirs'], separators=(',', ':'))}"
    )
    lines.extend(f"testing_{k}={_fmt_gh_val(v)}" for k, v in data["testing"].items())
    with output_path.open("a", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Detect FaserF repo archetype, capabilities & CI tier."
    )
    for flag, kw in (
        ("--repo-root", {"default": ".", "help": "Path to repository root"}),
        ("--project-type", {"default": "", "help": "Optional hint project type"}),
        ("--tier", {"default": "auto", "choices": ["auto", "short", "normal", "full"]}),
        ("--event", {"default": os.environ.get("GITHUB_EVENT_NAME", "push")}),
        ("--ref", {"default": os.environ.get("GITHUB_REF", "")}),
        ("--draft", {"action": "store_true", "help": "Mark PR as draft"}),
        ("--private", {"action": "store_true", "help": "Mark repository as private"}),
        (
            "--prerelease",
            {"action": "store_true", "help": "Mark release as prerelease"},
        ),
        ("--bump-level", {"default": "", "help": "Optional release bump level"}),
        ("--labels", {"default": "", "help": "Comma-separated PR labels"}),
        ("--changed-files", {"default": "", "help": "Comma-separated changed paths"}),
        ("--diff-base", {"default": "", "help": "Git ref to diff against HEAD"}),
        (
            "--github-output",
            {"default": "", "help": "Append outputs to GITHUB_OUTPUT file"},
        ),
        ("--pretty", {"action": "store_true", "help": "Pretty-print JSON"}),
    ):
        parser.add_argument(flag, **kw)
    args = parser.parse_args(argv)

    root = Path(args.repo_root).resolve()
    files = [
        f.strip().replace("\\", "/") for f in args.changed_files.split(",") if f.strip()
    ]
    if not files and args.diff_base:
        files = _git_changed_files(root, args.diff_base)
    labels = [lbl.strip() for lbl in args.labels.split(",") if lbl.strip()]
    matrix = detect_matrix(
        root,
        hint_type=args.project_type,
        requested_tier=args.tier,
        event_name=args.event,
        ref=args.ref,
        is_draft=args.draft,
        labels=labels,
        changed_files=files,
        is_private=args.private,
        is_prerelease=args.prerelease,
        bump_level=args.bump_level,
    )
    if args.github_output:
        _write_github_output(Path(args.github_output), matrix)
    print(json.dumps(matrix, indent=2 if args.pretty else None))
    return 0


if __name__ == "__main__":
    sys.exit(main())
