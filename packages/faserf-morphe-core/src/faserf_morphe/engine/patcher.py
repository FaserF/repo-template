"""Morphe (.mpp) and ReVanced (.rvp/.jar) APK patcher engine."""

from __future__ import annotations

import re
import subprocess
from collections.abc import Callable
from pathlib import Path

from faserf_morphe.models import PatchEngineKind, PatchJobConfig, PatchResult

CommandRunner = Callable[[list[str]], tuple[int, str, str]]
ApkResolver = Callable[[str], Path]

_APPLYING_ZERO_PATCHES = re.compile(r"applying\s+0\s+patches\b", re.IGNORECASE)
_FILTERING_PATCHES = re.compile(
    r"Filtering patches for\s+(\S+)\s+v(\S+(?:\s+build\s+\d+|\s*\(\d+\))?)",
    re.IGNORECASE,
)
_BUILD_SUFFIX = re.compile(r"(?:\s+build\s+\d+|\s*\(\d+\))\s*$", re.IGNORECASE)
_REVANCED_V6_PLUS = re.compile(r"revanced-cli-(?:[6-9]|\d{2,})(?:[.\-]|$)", re.IGNORECASE)


def _strip_build_suffix(version: str) -> str:
    return _BUILD_SUFFIX.sub("", version).strip()


def _normalize_version(version: str) -> str:
    cleaned = version.strip().lstrip("vV")
    return cleaned.lower()


def detect_engine(
    cli_jar: Path,
    patches_file: Path,
    source_hint: str = "",
) -> PatchEngineKind:
    """Auto-detect Morphe vs ReVanced engine from artifact names and extensions."""
    cli_name = cli_jar.name.lower()
    patch_name = patches_file.name.lower()
    patch_suffix = patches_file.suffix.lower()

    if "morphe-cli" in cli_name or patch_suffix == ".mpp":
        return PatchEngineKind.MORPHE
    if "revanced-cli" in cli_name or patch_suffix == ".rvp":
        return PatchEngineKind.REVANCED
    if "morphe" in cli_name or "morphe" in patch_name:
        return PatchEngineKind.MORPHE
    if "revanced" in cli_name or "revanced" in patch_name:
        return PatchEngineKind.REVANCED
    if patch_suffix == ".jar" and "patches" in patch_name:
        return PatchEngineKind.REVANCED
    if "morphe" in source_hint.lower() or "custom" in source_hint.lower():
        return PatchEngineKind.MORPHE
    return PatchEngineKind.REVANCED


def is_revanced_v6_or_newer(cli_jar: Path) -> bool:
    """Return True when the CLI jar filename indicates ReVanced CLI v6+."""
    return bool(_REVANCED_V6_PLUS.search(cli_jar.name))


def build_patch_command(
    config: PatchJobConfig,
    engine: PatchEngineKind | None = None,
    *,
    input_apk: Path | None = None,
    output_apk: Path | None = None,
    force: bool = False,
) -> list[str]:
    """Build a safe subprocess argv list (never shell=True) for patching."""
    selected = engine or detect_engine(config.cli_jar, config.patches_file, config.source)
    src_apk = input_apk if input_apk is not None else config.input_apk
    dst_apk = output_apk if output_apk is not None else config.output_apk

    argv: list[str] = [config.java_bin, "-jar", str(config.cli_jar), "patch"]

    if selected is PatchEngineKind.MORPHE:
        argv.extend(["--patches", str(config.patches_file), "--out", str(dst_apk)])
        argv.append(str(src_apk))
    elif is_revanced_v6_or_newer(config.cli_jar):
        argv.extend(["-p", str(config.patches_file), "-b", "--out", str(dst_apk)])
        argv.append(str(src_apk))
    else:
        argv.extend(["--patches", str(config.patches_file), "--out", str(dst_apk)])
        argv.append(str(src_apk))

    for patch in config.exclude_patches:
        argv.extend(["-d", patch])
    for patch in config.include_patches:
        argv.extend(["-e", patch])
    for opt_key, opt_val in config.patch_options:
        argv.append(f"-O{opt_key}={opt_val}")

    if force or config.force_flag:
        argv.append("-f")
    if config.extra_args:
        argv.extend(config.extra_args)

    return argv


def is_retryable_failure(output: str) -> bool:
    """Return True when CLI output indicates a version/fingerprint mismatch."""
    if not output:
        return False
    lowered = output.lower()
    return (
        "failed to match the fingerprint" in lowered
        or "patch.patchexception" in lowered
        or ("fingerprint" in lowered and "failed" in lowered)
        or "patching aborted" in lowered
    )


def should_force_build_suffix_match(output: str, downloaded_version: str) -> bool:
    """Return True when Morphe applied 0 patches only due to a build suffix mismatch."""
    if not output or not downloaded_version or not _APPLYING_ZERO_PATCHES.search(output):
        return False
    target_base = _normalize_version(_strip_build_suffix(downloaded_version))
    for match in _FILTERING_PATCHES.finditer(output):
        filtered = match.group(2).strip().rstrip(".")
        base = _strip_build_suffix(filtered)
        if base != filtered and _normalize_version(base) == target_base:
            return True
    return False


def unpatched_build_reason(output: str, downloaded_version: str) -> str | None:
    """Reject zero-patch or mismatched-version runs even if CLI exited 0."""
    if not output:
        return None
    if _APPLYING_ZERO_PATCHES.search(output):
        return (
            f"Patch CLI applied 0 patches to v{downloaded_version or 'unknown'}; "
            "refusing to accept an unpatched APK"
        )
    if downloaded_version:
        target = _normalize_version(_strip_build_suffix(downloaded_version))
        for match in _FILTERING_PATCHES.finditer(output):
            package = match.group(1)
            filtered = match.group(2).strip().rstrip(".")
            if _normalize_version(_strip_build_suffix(filtered)) != target:
                return (
                    f"Patch CLI filtered {package} v{filtered}, "
                    f"which does not match target v{downloaded_version}"
                )
    return None


def default_command_runner(argv: list[str]) -> tuple[int, str, str]:
    """Run argv safely without a shell and return (returncode, stdout, stderr)."""
    proc = subprocess.run(
        argv,
        shell=False,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    return proc.returncode, proc.stdout or "", proc.stderr or ""


def _build_version_sequence(config: PatchJobConfig) -> list[str]:
    versions: list[str] = []
    if config.version:
        versions.append(config.version)
    for fallback in config.fallback_versions:
        if fallback and fallback not in versions:
            versions.append(fallback)
    return versions or [""]


def run_patch_job(
    config: PatchJobConfig,
    *,
    runner: CommandRunner | None = None,
    resolve_apk: ApkResolver | None = None,
) -> PatchResult:
    """Execute a patch job with zero-patch guards, build-suffix retry, and version fallback."""
    exec_cmd = runner or default_command_runner
    engine = detect_engine(config.cli_jar, config.patches_file, config.source)
    versions = _build_version_sequence(config)

    attempts = 0
    last_rc = 0
    last_out = ""
    last_err = ""
    last_reason: str | None = None
    last_ver = versions[0]

    for idx, ver in enumerate(versions):
        last_ver = ver
        current_input = resolve_apk(ver) if (resolve_apk and ver) else config.input_apk
        forced_suffix = False

        argv = build_patch_command(
            config,
            engine=engine,
            input_apk=current_input,
            output_apk=config.output_apk,
        )
        attempts += 1
        rc, out, err = exec_cmd(argv)
        combined = "\n".join(part for part in (out, err) if part)

        if engine is PatchEngineKind.MORPHE and should_force_build_suffix_match(combined, ver):
            config.output_apk.unlink(missing_ok=True)
            forced_suffix = True
            forced_argv = build_patch_command(
                config,
                engine=engine,
                input_apk=current_input,
                output_apk=config.output_apk,
                force=True,
            )
            attempts += 1
            rc, out, err = exec_cmd(forced_argv)
            combined = "\n".join(part for part in (out, err) if part)

        last_rc, last_out, last_err = rc, out, err
        has_more = idx < len(versions) - 1

        if rc != 0:
            config.output_apk.unlink(missing_ok=True)
            last_reason = f"Patch CLI exited with code {rc}"
            if has_more and is_retryable_failure(combined):
                continue
            return PatchResult(
                success=False,
                engine=engine,
                output_apk=None,
                resolved_version=ver,
                stdout=out,
                stderr=err,
                return_code=rc,
                attempts=attempts,
                failure_reason=last_reason,
                forced_build_suffix=forced_suffix,
            )

        rejection = unpatched_build_reason(combined, ver)
        if rejection:
            config.output_apk.unlink(missing_ok=True)
            last_reason = rejection
            if has_more:
                continue
            return PatchResult(
                success=False,
                engine=engine,
                output_apk=None,
                resolved_version=ver,
                stdout=out,
                stderr=err,
                return_code=rc,
                attempts=attempts,
                failure_reason=rejection,
                forced_build_suffix=forced_suffix,
            )

        return PatchResult(
            success=True,
            engine=engine,
            output_apk=config.output_apk,
            resolved_version=ver,
            stdout=out,
            stderr=err,
            return_code=rc,
            attempts=attempts,
            forced_build_suffix=forced_suffix,
        )

    return PatchResult(
        success=False,
        engine=engine,
        output_apk=None,
        resolved_version=last_ver,
        stdout=last_out,
        stderr=last_err,
        return_code=last_rc,
        attempts=attempts,
        failure_reason=last_reason or "All version attempts exhausted",
    )
