"""Reusable Morphe/ReVanced patching, signing, publishing, and deployment library."""

from faserf_morphe.models import (
    BuildManifestEntry,
    DeployTarget,
    PatchEngineKind,
    PatchJobConfig,
    PatchResult,
    PublicRepoRefusedError,
    ReleaseArtifact,
    SecurityError,
)

__all__ = [
    "BuildManifestEntry",
    "DeployTarget",
    "PatchEngineKind",
    "PatchJobConfig",
    "PatchResult",
    "PublicRepoRefusedError",
    "ReleaseArtifact",
    "SecurityError",
]

__version__ = "0.1.0"
