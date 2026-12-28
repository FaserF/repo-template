"""Declarative TOML manifest parsing and validation for faserf-backup."""

from __future__ import annotations

import os
import re
import tomllib
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

_ENV_VAR_RE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\}")
VALID_MODES = frozenset({"file_pattern", "dated_dir", "snapshot_dir"})


def _expand_env(value: str) -> str:
    def _replace(match: re.Match[str]) -> str:
        name = match.group(1)
        return os.environ.get(name, "")

    return _ENV_VAR_RE.sub(_replace, value)


def _expand_str_list(items: Any) -> tuple[str, ...]:
    if items is None:
        return ()
    if not isinstance(items, list) or not all(isinstance(x, str) for x in items):
        raise ValueError("Expected list of strings in backup manifest")
    return tuple(_expand_env(x) for x in items)


@dataclass(frozen=True, slots=True)
class RemoteConfig:
    """Configuration for a single rclone remote and its binary."""

    name: str
    binary: str
    config_path: str
    remote_prefix: str
    transfers: int = 2
    checkers: int = 2
    tpslimit: int = 0
    tpslimit_burst: int = 0
    bwlimit: str = ""
    retries: int = 3
    extra_flags: tuple[str, ...] = ()

    def target(self, subpath: str = "") -> str:
        prefix = self.remote_prefix.rstrip("/")
        clean_sub = subpath.strip("/")
        if not clean_sub:
            return prefix
        return f"{prefix}/{clean_sub}"


@dataclass(frozen=True, slots=True)
class ProductSpec:
    """Mirror specification for one backed-up product or system."""

    name: str
    source_subpath: str
    target_subpath: str
    mode: str
    pattern: str = "*"
    sidecar_suffixes: tuple[str, ...] = ()
    keep_secondary: int = 1
    enabled: bool = True


@dataclass(frozen=True, slots=True)
class DrGuardConfig:
    """Disaster-recovery archive configuration for metadata-backed remotes."""

    enabled: bool = False
    archive_prefix: str = "teldrive-dr"
    primary_subpath: str = "teldrive-dr"
    keep_primary: int = 3
    pg_dump_cmd: str = ""
    pg_dump_filename: str = "teldrive_db.sql.gz"
    include_paths: tuple[str, ...] = ()
    r2_account_id: str = ""
    r2_api_token: str = ""
    r2_bucket: str = ""
    r2_object_prefix: str = "dr"


@dataclass(frozen=True, slots=True)
class NotifyConfig:
    """Optional notification webhook for backup failures."""

    enabled: bool = False
    ntfy_url: str = ""
    ntfy_token: str = ""
    webhook_url: str = ""
    min_level: str = "error"


@dataclass(frozen=True, slots=True)
class BackupManifest:
    """Complete declarative manifest loaded from TOML."""

    state_path: Path
    staging_dir: Path
    primary: RemoteConfig
    secondary: RemoteConfig
    products: tuple[ProductSpec, ...]
    min_free_bytes: int = 1024 * 1024 * 1024
    dr_guard: DrGuardConfig = field(default_factory=DrGuardConfig)
    notify: NotifyConfig = field(default_factory=NotifyConfig)


def _require_str(data: dict[str, Any], key: str, section: str) -> str:
    raw = data.get(key)
    if not isinstance(raw, str) or not raw.strip():
        raise ValueError(f"Missing or empty '{key}' in [{section}]")
    return _expand_env(raw.strip())


def _parse_remote(raw: dict[str, Any], section: str) -> RemoteConfig:
    transfers = int(raw.get("transfers", 2))
    checkers = int(raw.get("checkers", 2))
    retries = int(raw.get("retries", 3))
    if transfers < 1 or checkers < 1 or retries < 1:
        raise ValueError(f"[{section}] transfers/checkers/retries must be >= 1")
    return RemoteConfig(
        name=_require_str(raw, "name", section),
        binary=_expand_env(str(raw.get("binary", "rclone")).strip()),
        config_path=_require_str(raw, "config_path", section),
        remote_prefix=_require_str(raw, "remote_prefix", section),
        transfers=transfers,
        checkers=checkers,
        tpslimit=int(raw.get("tpslimit", 0)),
        tpslimit_burst=int(raw.get("tpslimit_burst", 0)),
        bwlimit=_expand_env(str(raw.get("bwlimit", "")).strip()),
        retries=retries,
        extra_flags=_expand_str_list(raw.get("extra_flags")),
    )


def _parse_product(raw: dict[str, Any], index: int) -> ProductSpec:
    section = f"products[{index}]"
    name = _require_str(raw, "name", section)
    source_subpath = _require_str(raw, "source_subpath", section).strip("/")
    target_subpath = _expand_env(str(raw.get("target_subpath", source_subpath)).strip()).strip("/")
    mode = _require_str(raw, "mode", section)
    if mode not in VALID_MODES:
        raise ValueError(f"[{section}] invalid mode {mode!r}; expected one of {sorted(VALID_MODES)}")
    keep_secondary = int(raw.get("keep_secondary", 1))
    if keep_secondary < 1:
        raise ValueError(f"[{section}] keep_secondary must be >= 1")
    pattern = _expand_env(str(raw.get("pattern", "*")).strip()) or "*"
    return ProductSpec(
        name=name,
        source_subpath=source_subpath,
        target_subpath=target_subpath,
        mode=mode,
        pattern=pattern,
        sidecar_suffixes=_expand_str_list(raw.get("sidecar_suffixes")),
        keep_secondary=keep_secondary,
        enabled=bool(raw.get("enabled", True)),
    )


def _parse_dr_guard(raw: dict[str, Any]) -> DrGuardConfig:
    if not raw:
        return DrGuardConfig()
    keep_primary = int(raw.get("keep_primary", 3))
    if keep_primary < 1:
        raise ValueError("[dr_guard] keep_primary must be >= 1")
    return DrGuardConfig(
        enabled=bool(raw.get("enabled", False)),
        archive_prefix=_expand_env(str(raw.get("archive_prefix", "teldrive-dr")).strip()),
        primary_subpath=_expand_env(str(raw.get("primary_subpath", "teldrive-dr")).strip()).strip("/"),
        keep_primary=keep_primary,
        pg_dump_cmd=_expand_env(str(raw.get("pg_dump_cmd", "")).strip()),
        pg_dump_filename=_expand_env(str(raw.get("pg_dump_filename", "teldrive_db.sql.gz")).strip()),
        include_paths=_expand_str_list(raw.get("include_paths")),
        r2_account_id=_expand_env(str(raw.get("r2_account_id", "")).strip()),
        r2_api_token=_expand_env(str(raw.get("r2_api_token", "")).strip()),
        r2_bucket=_expand_env(str(raw.get("r2_bucket", "")).strip()),
        r2_object_prefix=_expand_env(str(raw.get("r2_object_prefix", "dr")).strip()).strip("/"),
    )


def _parse_notify(raw: dict[str, Any]) -> NotifyConfig:
    if not raw:
        return NotifyConfig()
    return NotifyConfig(
        enabled=bool(raw.get("enabled", False)),
        ntfy_url=_expand_env(str(raw.get("ntfy_url", "")).strip()),
        ntfy_token=_expand_env(str(raw.get("ntfy_token", "")).strip()),
        webhook_url=_expand_env(str(raw.get("webhook_url", "")).strip()),
        min_level=_expand_env(str(raw.get("min_level", "error")).strip()),
    )


def load_manifest(path: Path | str) -> BackupManifest:
    """Load and validate a TOML backup manifest."""
    manifest_path = Path(path)
    raw_bytes = manifest_path.read_bytes()
    data = tomllib.loads(raw_bytes.decode("utf-8"))

    general = data.get("general", {})
    if not isinstance(general, dict):
        raise ValueError("[general] must be a TOML table")
    primary_raw = data.get("primary")
    secondary_raw = data.get("secondary")
    if not isinstance(primary_raw, dict) or not isinstance(secondary_raw, dict):
        raise ValueError("Manifest must define both [primary] and [secondary] tables")
    products_raw = data.get("products", [])
    if not isinstance(products_raw, list) or not products_raw:
        raise ValueError("Manifest must define at least one [[products]] entry")

    products = tuple(_parse_product(item, idx) for idx, item in enumerate(products_raw))
    seen: set[str] = set()
    for prod in products:
        if prod.name in seen:
            raise ValueError(f"Duplicate product name in manifest: {prod.name!r}")
        seen.add(prod.name)

    state_str = _expand_env(str(general.get("state_path", "/var/lib/faserf-backup/state.json")).strip())
    staging_str = _expand_env(str(general.get("staging_dir", "/tmp/faserf-backup-staging")).strip())
    min_free_mb = int(general.get("min_free_mb", 1024))
    if min_free_mb < 0:
        raise ValueError("[general] min_free_mb must be >= 0")

    return BackupManifest(
        state_path=Path(state_str),
        staging_dir=Path(staging_str),
        primary=_parse_remote(primary_raw, "primary"),
        secondary=_parse_remote(secondary_raw, "secondary"),
        products=products,
        min_free_bytes=min_free_mb * 1024 * 1024,
        dr_guard=_parse_dr_guard(data.get("dr_guard", {})),
        notify=_parse_notify(data.get("notify", {})),
    )
