"""Tests for Morphe/ReVanced patcher engine and APK signer."""

from __future__ import annotations

import base64
import stat
from pathlib import Path

import pytest

from faserf_morphe.engine.patcher import (
    build_patch_command,
    detect_engine,
    is_revanced_v6_or_newer,
    run_patch_job,
    should_force_build_suffix_match,
    unpatched_build_reason,
)
from faserf_morphe.engine.signer import (
    KeystoreConfig,
    SignerConfig,
    materialized_keystore,
    sign_apk,
)
from faserf_morphe.models import PatchEngineKind, PatchJobConfig


def test_detect_engine_morphe_vs_revanced() -> None:
    assert (
        detect_engine(Path("morphe-cli-1.2.0.jar"), Path("patches-3.0.mpp"))
        is PatchEngineKind.MORPHE
    )
    assert (
        detect_engine(Path("cli.jar"), Path("custom.mpp"))
        is PatchEngineKind.MORPHE
    )
    assert (
        detect_engine(Path("revanced-cli-6.0.0.jar"), Path("patches-5.0.rvp"))
        is PatchEngineKind.REVANCED
    )
    assert (
        detect_engine(Path("tool.jar"), Path("revanced-patches-4.0.jar"))
        is PatchEngineKind.REVANCED
    )
    assert (
        detect_engine(Path("tool.jar"), Path("bundle.bin"), source_hint="morphe")
        is PatchEngineKind.MORPHE
    )


def test_build_patch_command_flags_and_options() -> None:
    cfg_morphe = PatchJobConfig(
        app_name="sample-app",
        source="morphe",
        cli_jar=Path("morphe-cli-1.0.jar"),
        patches_file=Path("patches.mpp"),
        input_apk=Path("in.apk"),
        output_apk=Path("out.apk"),
        include_patches=("Hide Ads",),
        exclude_patches=("Debug Logs",),
        patch_options=(("theme", "dark"),),
    )
    cmd = build_patch_command(cfg_morphe)
    assert cmd[:4] == ["java", "-jar", "morphe-cli-1.0.jar", "patch"]
    assert "--patches" in cmd
    assert "--out" in cmd
    assert ["-d", "Debug Logs"] == cmd[cmd.index("-d") : cmd.index("-d") + 2]
    assert ["-e", "Hide Ads"] == cmd[cmd.index("-e") : cmd.index("-e") + 2]
    assert "-Otheme=dark" in cmd

    cfg_rv6 = PatchJobConfig(
        app_name="sample-app",
        source="revanced",
        cli_jar=Path("revanced-cli-6.1.0.jar"),
        patches_file=Path("patches.rvp"),
        input_apk=Path("in.apk"),
        output_apk=Path("out.apk"),
    )
    assert is_revanced_v6_or_newer(cfg_rv6.cli_jar) is True
    rv6_cmd = build_patch_command(cfg_rv6)
    assert "-p" in rv6_cmd
    assert "-b" in rv6_cmd

    cfg_rv5 = PatchJobConfig(
        app_name="sample-app",
        source="revanced",
        cli_jar=Path("revanced-cli-5.0.0.jar"),
        patches_file=Path("patches.rvp"),
        input_apk=Path("in.apk"),
        output_apk=Path("out.apk"),
    )
    assert is_revanced_v6_or_newer(cfg_rv5.cli_jar) is False
    assert "--patches" in build_patch_command(cfg_rv5)


def test_zero_patch_guard_and_build_suffix_detection() -> None:
    zero_out = "INFO: Filtering patches for com.example.app v19.10.0\nINFO: Applying 0 patches\n"
    reason = unpatched_build_reason(zero_out, "19.10.0")
    assert reason is not None
    assert "0 patches" in reason

    mismatch_out = "INFO: Filtering patches for com.example.app v18.0.0\nINFO: Applying 5 patches\n"
    assert unpatched_build_reason(mismatch_out, "19.10.0") is not None

    ok_out = "INFO: Filtering patches for com.example.app v19.10.0\nINFO: Applying 5 patches\n"
    assert unpatched_build_reason(ok_out, "19.10.0") is None

    suffix_out = (
        "INFO: Filtering patches for com.example.app v32.41.0(1667052)\n"
        "INFO: Applying 0 patches\n"
    )
    assert should_force_build_suffix_match(suffix_out, "32.41.0") is True
    assert should_force_build_suffix_match(ok_out, "32.41.0") is False


def test_run_patch_job_zero_patch_rejected(tmp_path: Path) -> None:
    out_apk = tmp_path / "out.apk"
    out_apk.write_bytes(b"fake")
    cfg = PatchJobConfig(
        app_name="sample-app",
        source="morphe",
        cli_jar=Path("morphe-cli.jar"),
        patches_file=Path("patches.mpp"),
        input_apk=tmp_path / "in.apk",
        output_apk=out_apk,
        version="2.0.0",
    )

    def runner(argv: list[str]) -> tuple[int, str, str]:
        return 0, "INFO: Applying 0 patches\n", ""

    result = run_patch_job(cfg, runner=runner)
    assert result.success is False
    assert result.failure_reason is not None
    assert "0 patches" in result.failure_reason
    assert not out_apk.exists()


def test_run_patch_job_force_suffix_and_version_fallback(tmp_path: Path) -> None:
    cfg_suffix = PatchJobConfig(
        app_name="sample-app",
        source="morphe",
        cli_jar=Path("morphe-cli.jar"),
        patches_file=Path("patches.mpp"),
        input_apk=tmp_path / "in.apk",
        output_apk=tmp_path / "out.apk",
        version="32.41.0",
    )
    seen_argvs: list[list[str]] = []

    def suffix_runner(argv: list[str]) -> tuple[int, str, str]:
        seen_argvs.append(argv)
        if "-f" not in argv:
            return (
                0,
                "INFO: Filtering patches for com.example.app v32.41.0(999)\nApplying 0 patches\n",
                "",
            )
        return 0, "INFO: Applying 4 patches\n", ""

    res_suffix = run_patch_job(cfg_suffix, runner=suffix_runner)
    assert res_suffix.success is True
    assert res_suffix.forced_build_suffix is True
    assert res_suffix.attempts == 2
    assert "-f" in seen_argvs[1]

    cfg_fb = PatchJobConfig(
        app_name="sample-app",
        source="revanced",
        cli_jar=Path("revanced-cli-6.0.0.jar"),
        patches_file=Path("patches.rvp"),
        input_apk=tmp_path / "in-default.apk",
        output_apk=tmp_path / "out-fb.apk",
        version="20.0.0",
        fallback_versions=("19.9.0",),
    )
    resolved: list[str] = []

    def fb_runner(argv: list[str]) -> tuple[int, str, str]:
        if "in-20.0.0.apk" in argv[-1]:
            return 1, "", "Failed to match the fingerprint"
        return 0, "INFO: Applying 12 patches\n", ""

    def resolve_apk(version: str) -> Path:
        resolved.append(version)
        return tmp_path / f"in-{version}.apk"

    res_fb = run_patch_job(cfg_fb, runner=fb_runner, resolve_apk=resolve_apk)
    assert res_fb.success is True
    assert res_fb.resolved_version == "19.9.0"
    assert res_fb.attempts == 2
    assert resolved == ["20.0.0", "19.9.0"]


def test_materialized_keystore_permissions_and_cleanup() -> None:
    payload = base64.b64encode(b"mock-keystore-bytes").decode("ascii")
    ks = KeystoreConfig(
        store_password="secret",
        key_alias="release",
        base64_data=payload,
    )
    recorded_path: Path | None = None
    with materialized_keystore(ks) as ks_path:
        recorded_path = ks_path
        assert ks_path.exists()
        assert ks_path.read_bytes() == b"mock-keystore-bytes"
        mode = stat.S_IMODE(ks_path.stat().st_mode)
        assert mode == 0o600

    assert recorded_path is not None
    assert not recorded_path.exists()


def test_materialized_keystore_cleanup_on_exception() -> None:
    payload = base64.b64encode(b"mock-keystore-bytes").decode("ascii")
    ks = KeystoreConfig(store_password="pw", key_alias="k", base64_data=payload)
    recorded_path: Path | None = None
    with pytest.raises(RuntimeError, match="boom"):
        with materialized_keystore(ks) as ks_path:
            recorded_path = ks_path
            assert ks_path.exists()
            raise RuntimeError("boom")
    assert recorded_path is not None
    assert not recorded_path.exists()


def test_sign_apk_with_apktool_fix_and_env_passwords(tmp_path: Path) -> None:
    calls: list[tuple[list[str], dict[str, str] | None]] = []

    def fake_runner(
        argv: list[str], extra_env: dict[str, str] | None
    ) -> tuple[int, str, str]:
        calls.append((argv, extra_env))
        return 0, "ok", ""

    ks_path = tmp_path / "test.p12"
    ks_path.write_bytes(b"ks")
    ks = KeystoreConfig(
        path=ks_path,
        store_password="store-secret",
        key_password="key-secret",
        key_alias="app-key",
    )
    res = sign_apk(
        tmp_path / "input.apk",
        tmp_path / "signed.apk",
        ks,
        signer_config=SignerConfig(enable_apktool_fix=True),
        runner=fake_runner,
    )
    assert res.success is True
    assert res.used_apktool_fix is True
    assert [c[0][0] for c in calls] == ["apktool", "apktool", "zipalign", "apksigner"]
    sign_argv, sign_env = calls[-1]
    assert "store-secret" not in " ".join(sign_argv)
    assert "key-secret" not in " ".join(sign_argv)
    assert sign_env is not None
    assert sign_env["MORPHE_SIGN_KS_PASS"] == "store-secret"
    assert sign_env["MORPHE_SIGN_KEY_PASS"] == "key-secret"
