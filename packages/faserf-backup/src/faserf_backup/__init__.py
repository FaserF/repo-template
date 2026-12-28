"""Centralized dual-replica backup orchestration and TelDrive CLI tooling."""

from faserf_backup.config import (
    BackupManifest,
    DrGuardConfig,
    NotifyConfig,
    ProductSpec,
    RemoteConfig,
    load_manifest,
)
from faserf_backup.mirror import MirrorEngine, MirrorResult, ProductStatus
from faserf_backup.selector import (
    RemoteEntry,
    SelectedArtifact,
    artifact_fingerprint,
    select_latest,
)

__all__ = [
    "BackupManifest",
    "DrGuardConfig",
    "MirrorEngine",
    "MirrorResult",
    "NotifyConfig",
    "ProductSpec",
    "ProductStatus",
    "RemoteConfig",
    "RemoteEntry",
    "SelectedArtifact",
    "artifact_fingerprint",
    "load_manifest",
    "select_latest",
]
__version__ = "1.0.0"
