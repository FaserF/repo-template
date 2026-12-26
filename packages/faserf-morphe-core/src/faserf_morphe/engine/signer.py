"""APK alignment, signing, and optional apktool resource-fix engine."""

from __future__ import annotations

import base64
import binascii
import os
import subprocess
import tempfile
from collections.abc import Callable, Iterator
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path

SignerRunner = Callable[[list[str], dict[str, str] | None], tuple[int, str, str]]

_KS_PASS_ENV = "MORPHE_SIGN_KS_PASS"
_KEY_PASS_ENV = "MORPHE_SIGN_KEY_PASS"


@dataclass(frozen=True)
class KeystoreConfig:
    """Signing keystore provided as an existing path or base64-encoded blob."""

    store_password: str
    key_alias: str
    key_password: str = ""
    path: Path | None = None
    base64_data: str = ""

    def resolved_key_password(self) -> str:
        return self.key_password or self.store_password


@dataclass(frozen=True)
class SignerConfig:
    """Tool binary paths and options for APK signing."""

    zipalign_bin: str = "zipalign"
    apksigner_bin: str = "apksigner"
    apktool_bin: str = "apktool"
    alignment: int = 4
    enable_apktool_fix: bool = False


@dataclass(frozen=True)
class SignResult:
    """Result of zipalign + apksigner (and optional apktool) signing workflow."""

    success: bool
    output_apk: Path | None
    used_apktool_fix: bool = False
    stdout: str = ""
    stderr: str = ""
    return_code: int = 0
    error: str | None = None


def build_zipalign_command(
    input_apk: Path,
    output_apk: Path,
    *,
    config: SignerConfig | None = None,
) -> list[str]:
    """Build safe argv for zipalign."""
    cfg = config or SignerConfig()
    return [
        cfg.zipalign_bin,
        "-p",
        "-f",
        str(cfg.alignment),
        str(input_apk),
        str(output_apk),
    ]


def build_apksigner_command(
    input_apk: Path,
    output_apk: Path,
    keystore_path: Path,
    key_alias: str,
    *,
    config: SignerConfig | None = None,
    ks_pass_env: str = _KS_PASS_ENV,
    key_pass_env: str = _KEY_PASS_ENV,
) -> list[str]:
    """Build safe argv for apksigner using env-var password references."""
    cfg = config or SignerConfig()
    return [
        cfg.apksigner_bin,
        "sign",
        "--ks",
        str(keystore_path),
        "--ks-pass",
        f"env:{ks_pass_env}",
        "--key-pass",
        f"env:{key_pass_env}",
        "--ks-key-alias",
        key_alias,
        "--in",
        str(input_apk),
        "--out",
        str(output_apk),
    ]


def build_apktool_decode_command(
    input_apk: Path,
    decode_dir: Path,
    *,
    config: SignerConfig | None = None,
) -> list[str]:
    """Build safe argv to decode resources with apktool (--no-src)."""
    cfg = config or SignerConfig()
    return [
        cfg.apktool_bin,
        "d",
        str(input_apk),
        "-o",
        str(decode_dir),
        "--force",
        "--no-src",
    ]


def build_apktool_build_command(
    decode_dir: Path,
    output_apk: Path,
    *,
    config: SignerConfig | None = None,
) -> list[str]:
    """Build safe argv to rebuild resources with apktool."""
    cfg = config or SignerConfig()
    return [cfg.apktool_bin, "b", str(decode_dir), "-o", str(output_apk)]


@contextmanager
def materialized_keystore(keystore: KeystoreConfig) -> Iterator[Path]:
    """Yield a readable keystore Path; base64 blobs become 0600 temp files cleaned in finally."""
    if keystore.path is not None:
        yield keystore.path
        return

    if not keystore.base64_data.strip():
        raise ValueError("KeystoreConfig requires either path or base64_data")

    try:
        raw_bytes = base64.b64decode(keystore.base64_data.strip(), validate=True)
    except (binascii.Error, ValueError) as exc:
        raise ValueError("Invalid base64 keystore payload") from exc

    fd, tmp_name = tempfile.mkstemp(prefix="morphe-ks-", suffix=".p12")
    tmp_path = Path(tmp_name)
    try:
        os.chmod(tmp_path, 0o600)
        with os.fdopen(fd, "wb") as handle:
            handle.write(raw_bytes)
        yield tmp_path
    finally:
        tmp_path.unlink(missing_ok=True)


def default_signer_runner(
    argv: list[str],
    extra_env: dict[str, str] | None = None,
) -> tuple[int, str, str]:
    """Execute a signing subprocess safely without shell=True."""
    env = os.environ.copy()
    if extra_env:
        env.update(extra_env)
    proc = subprocess.run(
        argv,
        shell=False,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        env=env,
        check=False,
    )
    return proc.returncode, proc.stdout or "", proc.stderr or ""


def _run_apktool_fix(
    input_apk: Path,
    work_dir: Path,
    cfg: SignerConfig,
    exec_cmd: SignerRunner,
) -> Path | None:
    decode_dir = work_dir / "decoded"
    fixed_apk = work_dir / "fixed.apk"
    rc_d, _, _ = exec_cmd(build_apktool_decode_command(input_apk, decode_dir, config=cfg), None)
    if rc_d != 0:
        return None
    rc_b, _, _ = exec_cmd(build_apktool_build_command(decode_dir, fixed_apk, config=cfg), None)
    if rc_b != 0:
        return None
    return fixed_apk


def sign_apk(
    input_apk: Path,
    output_apk: Path,
    keystore: KeystoreConfig,
    *,
    signer_config: SignerConfig | None = None,
    runner: SignerRunner | None = None,
) -> SignResult:
    """Align and sign an APK, with optional apktool decode/rebuild fallback."""
    cfg = signer_config or SignerConfig()
    exec_cmd = runner or default_signer_runner
    sign_env = {
        _KS_PASS_ENV: keystore.store_password,
        _KEY_PASS_ENV: keystore.resolved_key_password(),
    }

    with tempfile.TemporaryDirectory(prefix="morphe-sign-") as tmp_dir_name:
        work_dir = Path(tmp_dir_name)
        used_apktool = False
        candidate_apk = input_apk

        if cfg.enable_apktool_fix:
            fixed = _run_apktool_fix(input_apk, work_dir, cfg, exec_cmd)
            if fixed is not None:
                candidate_apk = fixed
                used_apktool = True

        with materialized_keystore(keystore) as ks_path:
            aligned_apk = work_dir / "aligned.apk"
            rc, out, err = exec_cmd(
                build_zipalign_command(candidate_apk, aligned_apk, config=cfg),
                None,
            )
            if rc != 0:
                return SignResult(
                    success=False,
                    output_apk=None,
                    used_apktool_fix=used_apktool,
                    stdout=out,
                    stderr=err,
                    return_code=rc,
                    error=f"zipalign failed with code {rc}",
                )

            rc, out, err = exec_cmd(
                build_apksigner_command(
                    aligned_apk,
                    output_apk,
                    ks_path,
                    keystore.key_alias,
                    config=cfg,
                ),
                sign_env,
            )
            if rc == 0:
                return SignResult(
                    success=True,
                    output_apk=output_apk,
                    used_apktool_fix=used_apktool,
                    stdout=out,
                    stderr=err,
                    return_code=0,
                )

            return SignResult(
                success=False,
                output_apk=None,
                used_apktool_fix=used_apktool,
                stdout=out,
                stderr=err,
                return_code=rc,
                error=f"apksigner failed with code {rc}",
            )
