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

__version__ = "12.6.10"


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
    for sub in ("backend", "server"):
        sub_req = pathlib.Path(sub) / "requirements.txt"
        if sub_req.is_file():
            _run([*inst, "-r", str(sub_req)])
        sub_pyproject = pathlib.Path(sub) / "pyproject.toml"
        if sub_pyproject.is_file():
            if _run([*inst, "-e", f"./{sub}[dev]"], check=False) != 0:
                _run([*inst, "-e", f"./{sub}"])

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
        if pathlib.Path("backend/app").is_dir():
            target = "backend/app"
        elif is_ha and pathlib.Path("custom_components").is_dir():
            target = "custom_components"
        else:
            target = "."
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
    "custom_components/*/faserf_update/**",
    "custom_components/*/faserf_update/*/*",
    "custom_components/*/frontend/panel_loader.py",
    "custom_components/*/ha_sentinel_discovery.py",
    "custom_components/*/opening_hours.py",
    "custom_components/*/panel_loader.py",
    "custom_components/*/portal_ast.py",
    "custom_components/*/self_update_marketplace.py",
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


def _detect_cov_targets(
    is_ha: bool, tests_dir: pathlib.Path | None = None
) -> list[str]:
    if is_ha and pathlib.Path("custom_components").is_dir():
        return ["custom_components"]
    if tests_dir == pathlib.Path("server/tests") and not pathlib.Path(
        "server/app"
    ).is_dir():
        server_root = pathlib.Path("server")
        if server_root.is_dir():
            subpkgs = [
                sub.as_posix()
                for sub in sorted(server_root.iterdir())
                if sub.is_dir()
                and sub.name != "tests"
                and not sub.name.startswith(".")
                and any(sub.rglob("*.py"))
            ]
            if subpkgs:
                return subpkgs
            if any(server_root.glob("*.py")):
                return ["server"]
    candidates = [
        d
        for d in ("app", "src", "backend/app", "server/app", "packages", "scripts")
        if pathlib.Path(d).is_dir() and any(pathlib.Path(d).rglob("*.py"))
    ]
    return candidates


def _detect_tests_dir() -> pathlib.Path | None:
    for d in ("tests", "backend/tests", "server/tests"):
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
    targets = _detect_cov_targets(is_ha, tests_dir)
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


def _load_ci_test_db(tpl_ref: str) -> object:
    here = pathlib.Path(__file__).resolve().parent
    local = pathlib.Path("scripts/ci_test_db.py")
    if not local.is_file() and (here / "ci_test_db.py").is_file():
        local = here / "ci_test_db.py"
    if not local.is_file():
        local = pathlib.Path("/tmp/ci_test_db.py")
        urllib.request.urlretrieve(
            f"https://raw.githubusercontent.com/FaserF/repo-template/{tpl_ref}/scripts/ci_test_db.py",
            local,
        )
    parent = str(local.resolve().parent)
    if parent not in sys.path:
        sys.path.insert(0, parent)
    import ci_test_db  # type: ignore[import-not-found]

    return ci_test_db


def _build_pythonpath() -> str:
    parts = [".", "backend", "server", "scripts"]
    pkgs_root = pathlib.Path("packages")
    if pkgs_root.is_dir():
        for src_dir in sorted(pkgs_root.glob("faserf-*/src")):
            if src_dir.is_dir():
                parts.append(str(src_dir))
    existing = os.environ.get("PYTHONPATH", "").strip()
    if existing:
        parts.extend(p for p in existing.split(os.pathsep) if p and p not in parts)
    return os.pathsep.join(parts)


def _detect_alembic_cwd() -> tuple[bool, pathlib.Path | None]:
    if pathlib.Path("alembic.ini").is_file():
        return True, None
    for sub in ("backend", "server"):
        if (pathlib.Path(sub) / "alembic.ini").is_file():
            return True, pathlib.Path(sub)
    return False, None


def main() -> int:
    tier = os.environ.get("TIER", "normal")
    is_ha = os.environ.get("IS_HA", "false") == "true"
    detected_alembic, alembic_cwd = _detect_alembic_cwd()
    has_alembic = os.environ.get("HAS_ALEMBIC", "false") == "true" or detected_alembic
    tpl_ref = os.environ.get("TPL_REF", "v11")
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

    db_mod = _load_ci_test_db(tpl_ref)
    use_pgvector = bool(db_mod.detect_pgvector_required(pathlib.Path(".")))  # type: ignore[attr-defined]
    db_info = None
    run_env = dict(os.environ)
    run_env["PYTHONPATH"] = _build_pythonpath()
    try:
        if use_pgvector:
            db_info = db_mod.ensure_pgvector()  # type: ignore[attr-defined]
            run_env["DATABASE_URL"] = db_info.database_url
            run_env["TEST_DATABASE_URL"] = db_info.database_url
            run_env["SYNC_DATABASE_URL"] = db_info.sync_database_url
            print(
                f"::notice::pgvector active (container={db_info.container_name or 'external'})"
            )

        if tier != "short" and has_alembic:
            import tempfile

            alembic_env = dict(run_env)
            tmp_db: pathlib.Path | None = None
            if not use_pgvector:
                fd, tmp_name = tempfile.mkstemp(prefix="faserf-alembic-", suffix=".db")
                os.close(fd)
                tmp_db = pathlib.Path(tmp_name)
                alembic_env.setdefault("DATABASE_URL", f"sqlite:///{tmp_db.as_posix()}")
            try:
                rc = subprocess.run(
                    ["alembic", "upgrade", "head"],
                    cwd=str(alembic_cwd) if alembic_cwd else None,
                    env=alembic_env,
                    check=False,
                ).returncode
                if rc != 0:
                    return rc
            finally:
                if tmp_db is not None and tmp_db.exists():
                    tmp_db.unlink(missing_ok=True)

        if _detect_tests_dir() is not None:
            cmd = _build_pytest_cmd(tier, is_ha, min_cov)
            rc = subprocess.run(cmd, env=run_env, check=False).returncode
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
        container_e2e = os.environ.get("CONTAINER_E2E", "").lower() == "true"
        if tier != "short" and health_url and not container_e2e:
            smoke = pathlib.Path("scripts/test_api_smoke.py")
            if not smoke.is_file():
                smoke = pathlib.Path("/tmp/test_api_smoke.py")
                urllib.request.urlretrieve(
                    f"https://raw.githubusercontent.com/FaserF/repo-template/{tpl_ref}/scripts/test_api_smoke.py",
                    smoke,
                )
            _run([sys.executable, str(smoke), "--health-url", health_url])
        return 0
    finally:
        if db_info is not None and db_info.started_container:
            db_mod.stop_container(db_info.container_name)  # type: ignore[attr-defined]


if __name__ == "__main__":
    raise SystemExit(main())
