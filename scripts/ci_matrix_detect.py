#!/usr/bin/env python3
"""Universal FaserF 11-Archetype Capability & 3-Tier CI Matrix Detector.

Reads `.github/repo-config.yml` (or `.github/hermes-repo.yml`), inspects the
repository layout, and optionally checks changed files to emit deterministic
GitHub Actions outputs for `short` / `normal` / `full` test tiers.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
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
except ImportError:
    from scripts.ci_matrix_capabilities import build_extended_outputs  # type: ignore[import-not-found,no-redef]

__version__ = "4.0.0"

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

FRONTEND_CANDIDATES = (
    ".",
    "frontend",
    "web",
    "admin",
    "panel",
    "pages-template",
    "frontend-template",
    "frontend-template/showcase",
)

DOCS_ONLY_SUFFIXES = (".md", ".mdx", ".rst", ".txt")
DOCS_ONLY_PREFIXES = (
    "docs/",
    ".github/ISSUE_TEMPLATE/",
    ".github/PULL_REQUEST_TEMPLATE",
)


def load_repo_config(repo_root: Path) -> dict[str, Any]:
    """Load `.github/repo-config.yml` or legacy `.github/hermes-repo.yml`."""
    for rel in (".github/repo-config.yml", ".github/hermes-repo.yml"):
        cfg_path = repo_root / rel
        if not cfg_path.is_file():
            continue
        if yaml is None:
            return {}
        try:
            loaded = yaml.safe_load(cfg_path.read_text(encoding="utf-8-sig"))
            return loaded if isinstance(loaded, dict) else {}
        except (OSError, ValueError, yaml.YAMLError):
            return {}
    return {}


def _has_glob(repo_root: Path, pattern: str) -> bool:
    return any(repo_root.glob(pattern))


def _has_shell_scripts(repo_root: Path) -> bool:
    if (repo_root / "tests" / "shell").is_dir() or (
        repo_root / "tests" / "installer"
    ).is_dir():
        return True
    skip_dirs = {
        ".git",
        "node_modules",
        ".venv",
        "venv",
        "dist",
        "build",
        ".dart_tool",
        "target",
        "__pycache__",
        ".astro",
    }
    try:
        for _root, dirs, files in os.walk(repo_root, followlinks=False):
            dirs[:] = [d for d in dirs if d not in skip_dirs]
            if any(f.endswith(".sh") for f in files):
                return True
    except OSError:
        return False
    return False


def _is_flutter_pubspec(pubspec: Path) -> bool:
    if not pubspec.is_file():
        return False
    try:
        content = pubspec.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return False
    return "flutter:" in content or "sdk: flutter" in content


def _classify_ui_mode(pkg_dir: Path, pkg_data: dict[str, Any], cfg_mode: str) -> str:
    if cfg_mode and cfg_mode != "none":
        return cfg_mode
    deps: dict[str, Any] = {}
    for section in ("dependencies", "devDependencies", "peerDependencies"):
        part = pkg_data.get(section)
        if isinstance(part, dict):
            deps.update(part)
    if "@astrojs/starlight" in deps:
        return "pages"
    if "astro" in deps:
        return "astro"
    if "@faserf/ha-ui" in deps or "lit" in deps:
        return "ha-panel"
    if "@faserf/addon-ui" in deps:
        return "addon-ui"
    if "react" in deps or "vue" in deps or "vite" in deps:
        return "web-spa"
    if (pkg_dir / "vite.config.ts").is_file() or (pkg_dir / "vite.config.js").is_file():
        return "web-spa"
    return "node-lib"


def discover_frontends(repo_root: Path, cfg: dict[str, Any]) -> list[dict[str, Any]]:
    """Discover JS/TS/Astro/SPA package directories across common repo layouts."""
    raw_fe = cfg.get("frontend")
    fe_cfg: dict[str, Any] = raw_fe if isinstance(raw_fe, dict) else {}
    cfg_mode = str(fe_cfg.get("mode") or "")
    found: list[dict[str, Any]] = []
    seen: set[str] = set()

    for rel in FRONTEND_CANDIDATES:
        pkg_dir = repo_root if rel == "." else repo_root / rel
        pkg_file = pkg_dir / "package.json"
        if not pkg_file.is_file():
            continue
        key = "." if rel == "." else rel
        if key in seen:
            continue
        seen.add(key)
        try:
            data = json.loads(pkg_file.read_text(encoding="utf-8-sig"))
            if not isinstance(data, dict):
                data = {}
        except (OSError, json.JSONDecodeError):
            data = {}
        raw_scripts = data.get("scripts")
        scripts: dict[str, Any] = raw_scripts if isinstance(raw_scripts, dict) else {}
        deps_all: dict[str, Any] = {}
        for sec in ("dependencies", "devDependencies"):
            if isinstance(data.get(sec), dict):
                deps_all.update(data[sec])
        found.append(
            {
                "dir": key,
                "mode": _classify_ui_mode(
                    pkg_dir, data, cfg_mode if rel != "." else ""
                ),
                "has_test": "test" in scripts,
                "has_lint": "lint" in scripts,
                "has_typecheck": "typecheck" in scripts or "type-check" in scripts,
                "has_build": "build" in scripts or "build:release" in scripts,
                "has_pwa": "vite-plugin-pwa" in deps_all
                or (pkg_dir / "public" / "sw-custom.js").is_file()
                or (pkg_dir / "public" / "manifest.webmanifest").is_file(),
            }
        )
    return found


def detect_archetype(
    repo_root: Path,
    cfg: dict[str, Any],
    hint_type: str = "",
) -> str:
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
    if (
        (repo_root / "pyproject.toml").is_file()
        or (repo_root / "setup.py").is_file()
        or (repo_root / "requirements.txt").is_file()
        or (repo_root / "requirements_test.txt").is_file()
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
    if repo_root.name.lower() in {
        "homeassistant",
        "faserf",
    }:
        return "config"
    return "generic"


def resolve_tier(
    requested: str,
    event_name: str,
    ref: str,
    is_draft: bool,
    labels: list[str],
    changed_files: list[str],
) -> str:
    """Determine CI execution tier: short, normal, or full."""
    req = (requested or "auto").strip().lower()
    if req in {"short", "normal", "full"}:
        return req

    label_set = {lbl.strip().lower() for lbl in labels if lbl.strip()}
    if (
        event_name in {"release", "schedule"}
        or ref.startswith("refs/tags/")
        or "full-ci" in label_set
    ):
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


def _compute_changed_domains(
    changed_files: list[str],
    tier: str,
    caps: dict[str, bool],
) -> dict[str, bool]:
    if tier == "full" or not changed_files:
        return {
            "backend": caps["is_python"]
            or caps["is_go"]
            or caps["is_dotnet"]
            or caps["is_flutter"]
            or caps["is_php"],
            "frontend": caps["is_node"],
            "infra": caps["is_docker"] or caps["is_shell"] or caps["is_docs"],
            "shell": caps["is_shell"],
        }

    wf_touched = any(
        f.startswith((".github/workflows/", "scripts/")) for f in changed_files
    )
    if wf_touched:
        return {
            "backend": caps["is_python"]
            or caps["is_go"]
            or caps["is_dotnet"]
            or caps["is_flutter"]
            or caps["is_php"],
            "frontend": caps["is_node"],
            "infra": True,
            "shell": caps["is_shell"],
        }

    fe_touched = any(
        f.startswith(
            (
                "frontend/",
                "web/",
                "admin/",
                "panel/",
                "pages-template/",
                "frontend-template/",
            )
        )
        or f.endswith(
            (
                ".ts",
                ".tsx",
                ".js",
                ".jsx",
                ".css",
                ".astro",
                ".mjs",
                "package.json",
                "package-lock.json",
            )
        )
        for f in changed_files
    )
    be_touched = any(
        f.endswith(
            (
                ".py",
                ".go",
                ".cs",
                ".csproj",
                ".sln",
                ".dart",
                ".php",
                "pyproject.toml",
                "go.mod",
                "go.sum",
                "Directory.Packages.props",
                "pubspec.yaml",
                "composer.json",
            )
        )
        or Path(f).name.startswith("requirements")
        and f.endswith(".txt")
        or f.startswith(
            ("app/", "backend/", "custom_components/", "src/", "lib/", "tests/")
        )
        for f in changed_files
    )
    shell_touched = any(
        f.endswith(".sh") or f.startswith(("tests/shell/", "tests/installer/"))
        for f in changed_files
    )
    infra_touched = shell_touched or any(
        f.startswith(("docs/", ".github/"))
        or f.endswith((".yml", ".yaml", ".md", "Dockerfile"))
        or "compose" in f
        for f in changed_files
    )
    return {
        "backend": be_touched
        and (
            caps["is_python"]
            or caps["is_go"]
            or caps["is_dotnet"]
            or caps["is_flutter"]
            or caps["is_php"]
        ),
        "frontend": fe_touched and caps["is_node"],
        "infra": infra_touched,
        "shell": shell_touched and caps["is_shell"],
    }


def _git_changed_files(repo_root: Path, base_ref: str) -> list[str]:
    if not base_ref:
        return []
    res = subprocess.run(
        ["git", "diff", "--name-only", base_ref, "HEAD"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if res.returncode != 0:
        return []
    return [
        line.strip().replace("\\", "/")
        for line in res.stdout.splitlines()
        if line.strip()
    ]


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
) -> dict[str, Any]:
    """Compute the full capability and tier matrix for a repository."""
    cfg = load_repo_config(repo_root)
    archetype = detect_archetype(repo_root, cfg, hint_type=hint_type)
    frontends = discover_frontends(repo_root, cfg)
    files = changed_files or []
    tier = resolve_tier(requested_tier, event_name, ref, is_draft, labels or [], files)

    is_ha = (repo_root / "custom_components").is_dir() or archetype == "ha-integration"
    is_addon = (
        (repo_root / "build.yaml").is_file()
        or (repo_root / "repository.yaml").is_file()
        or archetype == "ha-addon"
    )
    is_python = (
        is_ha
        or archetype in {"python", "docker-stack"}
        and (
            (repo_root / "pyproject.toml").is_file()
            or (repo_root / "requirements.txt").is_file()
            or (repo_root / "requirements_test.txt").is_file()
            or (repo_root / "app").is_dir()
            or (repo_root / "backend").is_dir()
        )
        or _has_glob(repo_root, "*.py")
        or (repo_root / "pyproject.toml").is_file()
        or (repo_root / "requirements_test.txt").is_file()
        or (repo_root / "requirements.txt").is_file()
    )
    is_go = (repo_root / "go.mod").is_file() or archetype == "go"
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
    is_docker = (
        (repo_root / "Dockerfile").is_file()
        or (repo_root / "compose.yaml").is_file()
        or (repo_root / "docker-compose.yml").is_file()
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
        or not (
            is_ha
            or is_addon
            or is_python
            or is_go
            or is_dotnet
            or is_flutter
            or is_php
            or is_node
            or is_docker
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
        "has_alembic": (repo_root / "alembic.ini").is_file()
        or (repo_root / "backend" / "alembic.ini").is_file(),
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


def _write_github_output(output_path: Path, data: dict[str, Any]) -> None:
    lines: list[str] = []
    for key in (
        "archetype",
        "tier",
        "is_ha",
        "is_addon",
        "is_python",
        "is_go",
        "is_dotnet",
        "is_flutter",
        "is_php",
        "is_node",
        "is_docker",
        "is_shell",
        "is_docs",
        "is_config_only",
        "has_pwa",
        "has_alembic",
        "ha_domain",
        "has_ha_panel",
        "has_jellyfin_plugin",
        "e2e_strategy",
        "heavy_job_hint",
        "deploy_komodo_stack_id",
        "changed_backend",
        "changed_frontend",
        "changed_infra",
        "changed_shell",
    ):
        val = data[key]
        lines.append(
            f"{key}={'true' if val is True else 'false' if val is False else val}"
        )
    lines.append(
        f"frontend_dirs={json.dumps(data['frontend_dirs'], separators=(',', ':'))}"
    )
    testing = data["testing"]
    for tkey in (
        "short_cmd",
        "normal_cmd",
        "full_cmd",
        "api_health_url",
        "e2e_start_cmd",
        "e2e_routes",
        "e2e_on_pr",
        "pwa_check",
        "ux_compliance",
        "ha_dev_on_pr",
        "container_e2e",
        "container_port",
        "container_env",
    ):
        tval = testing[tkey]
        lines.append(
            f"testing_{tkey}={'true' if tval is True else 'false' if tval is False else tval}"
        )
    with output_path.open("a", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Detect FaserF repo archetype, capabilities & CI tier."
    )
    parser.add_argument("--repo-root", default=".", help="Path to repository root")
    parser.add_argument("--project-type", default="", help="Optional hint project type")
    parser.add_argument(
        "--tier", default="auto", choices=["auto", "short", "normal", "full"]
    )
    parser.add_argument("--event", default=os.environ.get("GITHUB_EVENT_NAME", "push"))
    parser.add_argument("--ref", default=os.environ.get("GITHUB_REF", ""))
    parser.add_argument("--draft", action="store_true", help="Mark PR as draft")
    parser.add_argument("--labels", default="", help="Comma-separated PR labels")
    parser.add_argument(
        "--changed-files", default="", help="Comma-separated changed paths"
    )
    parser.add_argument("--diff-base", default="", help="Git ref to diff against HEAD")
    parser.add_argument(
        "--github-output", default="", help="Append outputs to GITHUB_OUTPUT file"
    )
    parser.add_argument("--pretty", action="store_true", help="Pretty-print JSON")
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
    )
    if args.github_output:
        _write_github_output(Path(args.github_output), matrix)
    print(json.dumps(matrix, indent=2 if args.pretty else None))
    return 0


if __name__ == "__main__":
    sys.exit(main())
