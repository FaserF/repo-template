# SPDX-License-Identifier: MIT
"""Tests for shared/logging/faserf-log.sh and scripts/verify_addon_logging.py."""
from __future__ import annotations

import os
import pathlib
import subprocess
import sys
import tempfile

REPO_ROOT = pathlib.Path(__file__).resolve().parents[1]
FASERF_LOG_SH = REPO_ROOT / "shared" / "logging" / "faserf-log.sh"
VERIFY_SCRIPT = REPO_ROOT / "scripts" / "verify_addon_logging.py"


def test_faserf_log_syntax():
    subprocess.run(["bash", "-n", str(FASERF_LOG_SH)], check=True)


def test_faserf_log_levels_redaction_and_json_format():
    with tempfile.TemporaryDirectory() as tmp:
        opts = pathlib.Path(tmp) / "options.json"
        opts.write_text('{"log_level": "info", "log_format": "json"}', encoding="utf-8")
        log_file = pathlib.Path(tmp) / "app.log"
        env = dict(
            os.environ,
            FASERF_OPTIONS_FILE=str(opts),
            FASERF_LOG_FILE=str(log_file),
            FASERF_LOG_LEVEL="",
            FASERF_LOG_FORMAT="",
        )
        res = subprocess.run(
            [
                "bash",
                "-c",
                f'source "{FASERF_LOG_SH}" && faserf_log_init test-addon && '
                'faserf_log_debug "hidden" && '
                'faserf_log_info "started token=supersecret123" && '
                'faserf_log_warning "Bearer eyJhbGciOiJIUzI1NiJ9.abc" && '
                'faserf_map_log_level nginx warning && '
                'faserf_map_log_level mpv debug',
            ],
            env=env,
            capture_output=True,
            text=True,
            check=True,
        )
        assert "hidden" not in res.stdout
        assert "supersecret123" not in res.stdout
        assert "[REDACTED]" in res.stdout
        assert '"origin":"backend"' in res.stdout
        assert "eyJhbGciOiJIUzI1NiJ9" not in res.stderr
        assert "[REDACTED]" in res.stderr
        assert "warn" in res.stdout
        assert "all=v" in res.stdout
        assert log_file.is_file()


def test_faserf_log_bashio_bridge_mode():
    res = subprocess.run(
        [
            "bash",
            "-c",
            f'bashio::log.level() {{ echo "LEVEL=$1"; }}; '
            f'bashio::log.info() {{ echo "BASHIO_INFO=$1"; }}; '
            f'bashio::config() {{ echo "info"; }}; '
            f'source "{FASERF_LOG_SH}" && faserf_log_init my-addon && faserf_log_info "ready"',
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    assert "LEVEL=info" in res.stdout
    assert "BASHIO_INFO=[my-addon] ready" in res.stdout


def test_verify_addon_logging_flags_missing_and_raw_echo():
    with tempfile.TemporaryDirectory() as tmp:
        bad = pathlib.Path(tmp) / "bad-addon"
        (bad / "rootfs").mkdir(parents=True)
        (bad / "config.yaml").write_text("name: Bad\noptions: {}\nschema: {}\n", encoding="utf-8")
        (bad / "rootfs" / "run.sh").write_text("#!/usr/bin/env bash\necho 'raw status'\n", encoding="utf-8")
        res = subprocess.run([sys.executable, str(VERIFY_SCRIPT), tmp], capture_output=True, text=True)
        assert res.returncode == 1
        assert "MISSING_LOG_LEVEL_OPTION" in res.stdout
        assert "RAW_ECHO" in res.stdout

        good = pathlib.Path(tmp) / "good-addon"
        (good / "rootfs").mkdir(parents=True)
        (good / "translations").mkdir(parents=True)
        (good / "config.yaml").write_text(
            'name: Good\noptions:\n  log_level: "info"\nschema:\n  log_level: list(trace|debug|info|notice|warning|error|fatal)\n',
            encoding="utf-8",
        )
        (good / "translations" / "en.yaml").write_text("configuration:\n  log_level:\n    name: Log level\n", encoding="utf-8")
        (good / "rootfs" / "run.sh").write_text("#!/usr/bin/env bash\nbashio::log.info 'ok'\n", encoding="utf-8")
        bad_dir = bad
        for p in bad_dir.rglob("*"):
            if p.is_file():
                p.unlink()
        (bad_dir / "rootfs").rmdir()
        bad_dir.rmdir()
        res_ok = subprocess.run([sys.executable, str(VERIFY_SCRIPT), tmp], capture_output=True, text=True)
        assert res_ok.returncode == 0
        assert "1/1 passed" in res_ok.stdout
