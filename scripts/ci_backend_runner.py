#!/usr/bin/env python3
"""Python backend CI runner extracted from reusable-ci-core.yml."""

from __future__ import annotations

import configparser
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import urllib.request

__version__ = "8.7.1"


def _run(cmd: list[str], cwd: pathlib.Path | None = None, check: bool = True) -> int:
    proc = subprocess.run(cmd, cwd=str(cwd) if cwd else None, check=False)
    if check and proc.returncode != 0:
        raise SystemExit(proc.returncode)
    return proc.returncode


def _has_import(mod: str) -> bool:
    return (
        subprocess.run(
            [sys.executable, "-c", f"import {mod}"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            check=False,
        ).returncode
        == 0
    )


def _installer() -> list[str]:
    _run([sys.executable, "-m", "pip", "install", "--quiet", "uv"], check=False)
    if shutil.which("uv"):
        return ["uv", "pip", "install", "--system", "--quiet"]
    return [sys.executable, "-m", "pip", "install", "--quiet"]


def _install_deps(inst: list[str], is_ha: bool) -> None:
    req_test = pathlib.Path("requirements_test.txt")
    req = pathlib.Path("requirements.txt")
    if req_test.is_file():
        _run([*inst, "-r", str(req_test)])
    elif req.is_file():
        _run([*inst, "-r", str(req)])
    backend_req = pathlib.Path("backend/requirements.txt")
    if backend_req.is_file():
        _run([*inst, "-r", str(backend_req)])

    central = req_test.is_file() and bool(
        re.search(
            r"^faserf-(ha-templates|addon-sdk)\[[^]]*test",
            req_test.read_text(encoding="utf-8", errors="ignore"),
            re.MULTILINE,
        )
    )
    if central:
        for mod, pkg in (
            ("pytest", "pytest"),
            ("pytest_asyncio", "pytest-asyncio"),
            ("pytest_timeout", "pytest-timeout"),
            ("pytest_cov", "pytest-cov"),
            ("ruff", "ruff"),
            ("yaml", "pyyaml"),
            ("mypy", "mypy"),
        ):
            if not _has_import(mod):
                print(
                    f"::warning::{mod} missing from central toolchain, installing unpinned"
                )
                _run([*inst, pkg])
    else:
        _run(
            [
                *inst,
                "pytest",
                "pytest-asyncio",
                "pytest-timeout",
                "pytest-cov",
                "ruff",
                "pyyaml",
            ]
        )

    if not is_ha:
        return
    if not _has_import("pytest_homeassistant_custom_component"):
        _run([*inst, "pytest-homeassistant-custom-component"])
    has_recover = (
        subprocess.run(
            [
                sys.executable,
                "-c",
                "import habluetooth.util as u; assert hasattr(u, 'recover_adapter')",
            ],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            check=False,
        ).returncode
        == 0
    )
    if not has_recover:
        _run([*inst, "habluetooth<6.0.0"])
    ha_reqs = [
        r
        for mf in sorted(pathlib.Path("custom_components").glob("*/manifest.json"))
        for r in json.loads(mf.read_text(encoding="utf-8-sig")).get("requirements", [])
        if isinstance(r, str)
        and r.startswith(("faserf-ha-templates", "faserf-addon-sdk"))
    ]
    if ha_reqs:
        import re as _re

        _wpat = _re.compile(
            r"(releases/download/v([0-9.]+)/faserf_(?:ha_templates|addon_sdk)-)[0-9.]+(-py3-none-any\.whl)"
        )
        ha_reqs = [_wpat.sub(r"\g<1>\g<2>\g<3>", r) for r in ha_reqs]
        _run([sys.executable, "-m", "pip", "install", "--no-deps", *ha_reqs])
    if not _has_import("faserf_ha_templates") and _uses_ha_templates():
        for target in (
            "https://github.com/FaserF/repo-template/releases/download/v8.2.1/faserf_ha_templates-8.2.1-py3-none-any.whl",
            "https://github.com/FaserF/repo-template/releases/download/v8.0.8/faserf_ha_templates-8.0.8-py3-none-any.whl",
            "faserf-ha-templates",
        ):
            if _run([*inst, "--no-deps", target], check=False) == 0:
                break


def _uses_ha_templates() -> bool:
    for root_name in ("custom_components", "tests"):
        root = pathlib.Path(root_name)
        if not root.is_dir():
            continue
        for p in root.rglob("*.py"):
            if "faserf_ha_templates" in p.read_text(encoding="utf-8", errors="ignore"):
                return True
    return False


def _run_ruff_and_mypy(inst: list[str], tier: str, is_ha: bool) -> None:
    if pathlib.Path(".github/faserf/ruff.toml").is_file():
        pyproject = pathlib.Path("pyproject.toml")
        has_local = (
            pathlib.Path("ruff.toml").is_file()
            or pathlib.Path(".ruff.toml").is_file()
            or (
                pyproject.is_file()
                and "[tool.ruff"
                in pyproject.read_text(encoding="utf-8", errors="ignore")
            )
        )
        _run(
            ["ruff", "check", "."]
            if has_local
            else ["ruff", "check", "--config", ".github/faserf/ruff.toml", "."]
        )
    else:
        _run(["ruff", "check", "--select", "E,F,W,I,UP", "--ignore", "E501,C901", "."])

    mypy_args: list[str] = []
    if pathlib.Path(".github/faserf/mypy.ini").is_file():
        mypy_cfg = pathlib.Path(".github/faserf/mypy.ini")
        if pathlib.Path("mypy.local.ini").is_file():
            mypy_cfg = (
                pathlib.Path(os.environ.get("RUNNER_TEMP", "/tmp")) / "faserf-mypy.ini"
            )
            cfg = configparser.ConfigParser(interpolation=None)
            cfg.optionxform = str  # type: ignore[assignment]
            cfg.read([".github/faserf/mypy.ini", "mypy.local.ini"], encoding="utf-8")
            with mypy_cfg.open("w", encoding="utf-8") as fh:
                cfg.write(fh)
        mypy_args = ["--config-file", str(mypy_cfg)]
    elif pathlib.Path("mypy.local.ini").is_file():
        mypy_args = ["--config-file", "mypy.local.ini"]

    pyproject = pathlib.Path("pyproject.toml")
    has_mypy = (
        bool(mypy_args)
        or pathlib.Path("mypy.ini").is_file()
        or (
            pyproject.is_file()
            and "[tool.mypy]" in pyproject.read_text(encoding="utf-8", errors="ignore")
        )
    )
    if tier != "short" and has_mypy:
        if not _has_import("mypy"):
            _run([*inst, "mypy"])
        target = (
            "custom_components"
            if is_ha and pathlib.Path("custom_components").is_dir()
            else "."
        )
        _run(["mypy", "--no-warn-unused-ignores", *mypy_args, target])


_SYNCED_HA_BASE_OMIT = (
    "custom_components/*/*_base.py",
    "custom_components/*/addon_discovery.py",
    "custom_components/*/config_flow_helpers.py",
    "custom_components/*/config_flow_introspection.py",
    "custom_components/*/config_flow_privacy.py",
    "custom_components/*/config_flow_progress.py",
    "custom_components/*/config_flow_selectors.py",
    "custom_components/*/dashboard_bundle.py",
    "custom_components/*/faserf_update/*",
    "custom_components/*/frontend/panel_loader.py",
    "custom_components/*/ha_sentinel_discovery.py",
    "custom_components/*/opening_hours.py",
    "custom_components/*/panel_loader.py",
    "custom_components/*/portal_ast.py",
    "custom_components/*/standalone_pwa.py",
    "custom_components/*/standalone_pwa_assets.py",
)


def _write_ha_cov_config() -> pathlib.Path | None:
    if pathlib.Path(".coveragerc").is_file():
        return None
    pyproject = pathlib.Path("pyproject.toml")
    if pyproject.is_file() and "[tool.coverage" in pyproject.read_text(
        encoding="utf-8", errors="ignore"
    ):
        return None
    cfg_path = (
        pathlib.Path(os.environ.get("RUNNER_TEMP", "/tmp")) / "faserf-ha.coveragerc"
    )
    cfg_path.parent.mkdir(parents=True, exist_ok=True)
    lines = ["[run]", "omit ="] + [f"    {p}" for p in _SYNCED_HA_BASE_OMIT]
    cfg_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return cfg_path


def _detect_cov_targets(is_ha: bool) -> list[str]:
    if is_ha and pathlib.Path("custom_components").is_dir():
        return ["custom_components"]
    candidates = [
        d
        for d in ("app", "src", "backend/app", "packages", "scripts")
        if pathlib.Path(d).is_dir() and any(pathlib.Path(d).rglob("*.py"))
    ]
    return candidates


def _detect_tests_dir() -> pathlib.Path | None:
    for d in ("tests", "backend/tests"):
        p = pathlib.Path(d)
        if p.is_dir() and any(p.rglob("test_*.py")):
            return p
    return None


def _build_pytest_cmd(tier: str, is_ha: bool, min_cov: str) -> list[str]:
    tests_dir = _detect_tests_dir()
    test_arg = f"{tests_dir.as_posix()}/" if tests_dir else "tests/"
    if tier == "short":
        return [
            sys.executable,
            "-m",
            "pytest",
            test_arg,
            "-q",
            "--maxfail=3",
            "-m",
            "not slow and not e2e and not live",
            "--timeout=30",
        ]
    cmd = [sys.executable, "-m", "pytest", test_arg, "-v", "--timeout=60"]
    targets = _detect_cov_targets(is_ha)
    for t in targets:
        cmd.append(f"--cov={t}")
    if targets:
        if is_ha:
            cov_cfg = _write_ha_cov_config()
            if cov_cfg is not None:
                cmd.append(f"--cov-config={cov_cfg}")
        cmd.append("--cov-report=xml")
        cmd.append("--cov-report=term-missing:skip-covered")
        try:
            cov_val = int(float(min_cov))
        except ValueError:
            cov_val = 70
        if cov_val > 0:
            cmd.append(f"--cov-fail-under={cov_val}")
    return cmd


def main() -> int:
    tier = os.environ.get("TIER", "normal")
    is_ha = os.environ.get("IS_HA", "false") == "true"
    has_alembic = os.environ.get("HAS_ALEMBIC", "false") == "true"
    tpl_ref = os.environ.get("TPL_REF", "v8")
    min_cov = os.environ.get("MIN_COVERAGE", "70")
    inst = _installer()
    _install_deps(inst, is_ha)
    _run_ruff_and_mypy(inst, tier, is_ha)

    if (
        tier != "short"
        and is_ha
        and pathlib.Path("script/check_quality_scale.py").is_file()
    ):
        _run([*inst, "packaging"])
        _run([sys.executable, "script/check_quality_scale.py"])
    if tier != "short" and has_alembic:
        alembic_env = dict(os.environ)
        alembic_env.setdefault("DATABASE_URL", "sqlite:///./.tmp-ci-alembic.db")
        alembic_cwd = (
            pathlib.Path("backend")
            if pathlib.Path("backend/alembic.ini").is_file()
            else None
        )
        rc = subprocess.run(
            ["alembic", "upgrade", "head"],
            cwd=str(alembic_cwd) if alembic_cwd else None,
            env=alembic_env,
            check=False,
        ).returncode
        if rc != 0:
            return rc

    env = dict(os.environ)
    env["PYTHONPATH"] = f".{os.pathsep}scripts"
    if _detect_tests_dir() is not None:
        cmd = _build_pytest_cmd(tier, is_ha, min_cov)
        rc = subprocess.run(cmd, env=env, check=False).returncode
        if rc != 0:
            return rc

    for t_name, env_key in (
        ("short", "SHORT_CMD"),
        ("normal", "NORMAL_CMD"),
        ("full", "FULL_CMD"),
    ):
        extra = os.environ.get(env_key, "")
        if tier == t_name and extra:
            _run(["bash", "-c", extra])

    health_url = os.environ.get("API_HEALTH_URL", "")
    if tier != "short" and health_url:
        smoke = pathlib.Path("scripts/test_api_smoke.py")
        if not smoke.is_file():
            smoke = pathlib.Path("/tmp/test_api_smoke.py")
            urllib.request.urlretrieve(
                f"https://raw.githubusercontent.com/FaserF/repo-template/{tpl_ref}/scripts/test_api_smoke.py",
                smoke,
            )
        _run([sys.executable, str(smoke), "--health-url", health_url])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
