"""ADB, server sync, and validation CLI helpers for unified launcher config v2."""

from __future__ import annotations

import json
import os
import re
import subprocess
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

_ENV_PLACEHOLDER_RE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\}")
_SECRET_KEYS = {
    "pin", "pinsalt", "pinhash", "token", "apikey", "api_key", "password", "secret",
    "hatoken", "ha_token", "mediahubtoken", "media_hub_token", "hermestoken", "hermes_token",
    "jellyfinapikey", "jellyfin_api_key", "seerrapikey", "seerr_api_key", "mqttpassword", "mqtt_password",
}
DEFAULT_REMOTE_ACTION = "de.fabiseitz.launcher.CONFIG_CMD"
DEFAULT_REMOTE_RECEIVER = "de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver"


def _is_secret_key(key: str) -> bool:
    norm = key.strip().lower()
    if norm in _SECRET_KEYS:
        return True
    if norm.endswith(("enabled", "url", "host")):
        return False
    return norm.endswith(("token", "apikey", "api_key", "password", "secret", "pinsalt", "pinhash"))


def find_raw_secrets(obj: Any, prefix: str = "") -> list[str]:
    found: list[str] = []
    if isinstance(obj, dict):
        for k, v in obj.items():
            path = f"{prefix}.{k}" if prefix else str(k)
            if _is_secret_key(str(k)) and v is not None:
                s = str(v).strip()
                if s and not (s.startswith("${") and s.endswith("}")):
                    found.append(path)
            else:
                found.extend(find_raw_secrets(v, path))
    elif isinstance(obj, list):
        for idx, item in enumerate(obj):
            found.extend(find_raw_secrets(item, f"{prefix}[{idx}]"))
    return found


def hydrate_env_placeholders(raw: str, env: dict[str, str] | None = None) -> tuple[str, list[str]]:
    source = env if env is not None else dict(os.environ)
    missing: list[str] = []

    def _replace(match: re.Match[str]) -> str:
        name = match.group(1)
        if name in source and source[name]:
            return source[name]
        missing.append(name)
        return match.group(0)

    return _ENV_PLACEHOLDER_RE.sub(_replace, raw), sorted(set(missing))


def validate_config_file(path: Path, *, allow_secrets: bool = False, schema_path: Path | None = None) -> dict[str, Any]:
    raw = path.read_text(encoding="utf-8")
    data = json.loads(raw)
    if not isinstance(data, dict):
        return {"ok": False, "error": "Root JSON must be an object"}
    meta = data.get("meta")
    if not isinstance(meta, dict) or meta.get("format") != "faserf.launcher.config" or meta.get("schemaVersion") != 2:
        return {"ok": False, "error": "Invalid meta.format or meta.schemaVersion (expected v2)"}

    if schema_path and schema_path.is_file():
        import jsonschema  # type: ignore[import-untyped]

        schema = json.loads(schema_path.read_text(encoding="utf-8"))
        jsonschema.Draft202012Validator(schema).validate(data)

    leaked = find_raw_secrets(data.get("sections", {}))
    if leaked and not allow_secrets:
        return {"ok": False, "error": "Unredacted secrets detected in sections", "secret_paths": leaked}
    return {
        "ok": True,
        "platform": meta.get("platform"),
        "deviceId": meta.get("deviceId"),
        "contentSha256": meta.get("contentSha256", ""),
        "leakedSecrets": leaked,
    }


def _adb_base(serial: str | None) -> list[str]:
    return ["adb", "-s", serial] if serial else ["adb"]


def _parse_broadcast_data(output: str) -> dict[str, Any]:
    marker = "data=\""
    idx = output.find(marker)
    if idx == -1:
        return {"ok": "result=-1" in output, "raw": output.strip()}
    start = idx + len(marker)
    end = output.rfind("\"")
    if end <= start:
        return {"ok": False, "raw": output.strip()}
    payload = output[start:end].replace("\\\"", "\"")
    try:
        return json.loads(payload)
    except json.JSONDecodeError:
        return {"ok": False, "raw": payload}


def adb_export_config(
    *,
    out_path: Path,
    serial: str | None = None,
    fmt: str = "json",
    include_secrets: bool = False,
    passphrase: str = "",
    package: str = "de.fabiseitz.launcher",
    receiver: str = DEFAULT_REMOTE_RECEIVER,
) -> dict[str, Any]:
    ext = "zip" if fmt == "zip" else "json"
    remote_path = f"/sdcard/Android/data/{package}/files/launcher-export.{ext}"
    cmd = [
        *_adb_base(serial), "shell", "am", "broadcast",
        "-a", DEFAULT_REMOTE_ACTION, "-n", receiver,
        "--es", "cmd", "export_full_config",
        "--es", "path", remote_path,
        "--es", "format", ext,
        "--es", "include_secrets", "true" if include_secrets else "false",
    ]
    if passphrase:
        cmd.extend(["--es", "passphrase", passphrase])
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False, timeout=60)
    res = _parse_broadcast_data(proc.stdout)
    if not res.get("ok"):
        return res
    actual_remote = str(res.get("path") or remote_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    pull = subprocess.run([*_adb_base(serial), "pull", actual_remote, str(out_path)], capture_output=True, text=True, check=False, timeout=60)
    subprocess.run([*_adb_base(serial), "shell", "rm", "-f", actual_remote], capture_output=True, text=True, check=False, timeout=15)
    if pull.returncode != 0:
        return {"ok": False, "error": pull.stderr.strip() or pull.stdout.strip()}
    return {**res, "local_path": str(out_path)}


def adb_import_config(
    *,
    in_path: Path,
    serial: str | None = None,
    sections: str = "all",
    mode: str = "replace",
    grant_widgets: bool = False,
    hydrate_env: bool = False,
    passphrase: str = "",
    package: str = "de.fabiseitz.launcher",
    receiver: str = DEFAULT_REMOTE_RECEIVER,
) -> dict[str, Any]:
    missing_env: list[str] = []
    temp_file: Path | None = None
    push_source = in_path
    if hydrate_env and in_path.suffix.lower() == ".json":
        hydrated, missing_env = hydrate_env_placeholders(in_path.read_text(encoding="utf-8"))
        temp_file = in_path.with_name(f".{in_path.stem}.hydrated.tmp.json")
        temp_file.write_text(hydrated, encoding="utf-8")
        push_source = temp_file
    ext = "zip" if in_path.suffix.lower() == ".zip" else "json"
    remote_path = f"/sdcard/Android/data/{package}/files/launcher-import.{ext}"
    try:
        subprocess.run([*_adb_base(serial), "shell", "mkdir", "-p", f"/sdcard/Android/data/{package}/files"], capture_output=True, check=False, timeout=15)
        push = subprocess.run([*_adb_base(serial), "push", str(push_source), remote_path], capture_output=True, text=True, check=False, timeout=60)
        if push.returncode != 0:
            return {"ok": False, "error": push.stderr.strip() or push.stdout.strip()}
        if grant_widgets:
            subprocess.run([*_adb_base(serial), "shell", "appwidget", "grantbind", "--package", package], capture_output=True, text=True, check=False, timeout=15)
        cmd = [
            *_adb_base(serial), "shell", "am", "broadcast",
            "-a", DEFAULT_REMOTE_ACTION, "-n", receiver,
            "--es", "cmd", "import_full_config",
            "--es", "path", remote_path,
            "--es", "sections", sections,
            "--es", "mode", mode,
        ]
        if passphrase:
            cmd.extend(["--es", "passphrase", passphrase])
        proc = subprocess.run(cmd, capture_output=True, text=True, check=False, timeout=90)
        res = _parse_broadcast_data(proc.stdout)
        subprocess.run([*_adb_base(serial), "shell", "rm", "-f", remote_path], capture_output=True, text=True, check=False, timeout=15)
        if missing_env:
            res["missing_env"] = missing_env
        return res
    finally:
        if temp_file and temp_file.exists():
            temp_file.unlink(missing_ok=True)


def server_push_config(
    *,
    base_url: str,
    token: str,
    device_id: str,
    platform: str,
    in_path: Path,
    app_version: str = "cli",
    note: str = "faserf-ctl",
) -> dict[str, Any]:
    raw = in_path.read_bytes()
    content_sha = ""
    if in_path.suffix.lower() == ".json":
        meta = json.loads(raw.decode("utf-8")).get("meta", {})
        content_sha = str(meta.get("contentSha256") or "")
    boundary = "----FaserfLauncherBackupBoundary"
    ext = "zip" if in_path.suffix.lower() == ".zip" else "json"
    mime = "application/zip" if ext == "zip" else "application/json"
    parts: list[bytes] = []
    for k, v in (
        ("device_id", device_id),
        ("platform", platform),
        ("app_version", app_version),
        ("note", note),
        ("content_sha256", content_sha),
        ("auto", "false"),
    ):
        parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n".encode("utf-8"))
    parts.append(
        f"--{boundary}\r\nContent-Disposition: form-data; name=\"archive\"; filename=\"latest.{ext}\"\r\n"
        f"Content-Type: {mime}\r\n\r\n".encode("utf-8") + raw + b"\r\n"
    )
    parts.append(f"--{boundary}--\r\n".encode("utf-8"))
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/api/v1/launcher/backups",
        data=b"".join(parts),
        method="POST",
        headers={
            "Content-Type": f"multipart/form-data; boundary={boundary}",
            **({"Authorization": f"Bearer {token}"} if token else {}),
        },
    )
    with urllib.request.urlopen(req, timeout=60) as resp:  # noqa: S310
        return json.loads(resp.read().decode("utf-8"))


def server_pull_config(*, base_url: str, token: str, device_id: str, out_path: Path) -> dict[str, Any]:
    q = urllib.parse.urlencode({"device_id": device_id})
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/api/v1/launcher/backups/latest?{q}",
        method="GET",
        headers={"Authorization": f"Bearer {token}"} if token else {},
    )
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:  # noqa: S310
            data = resp.read()
            out_path.parent.mkdir(parents=True, exist_ok=True)
            out_path.write_bytes(data)
            return {
                "ok": True,
                "path": str(out_path),
                "bytes": len(data),
                "sha256": resp.headers.get("X-Backup-Sha256", ""),
                "platform": resp.headers.get("X-Backup-Platform", ""),
            }
    except urllib.error.HTTPError as err:
        return {"ok": False, "status": err.code, "error": err.reason}
