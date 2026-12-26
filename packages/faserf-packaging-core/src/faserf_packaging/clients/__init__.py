"""External API clients for Intune, Exchange Online, Winget, and GitHub Gist Sync."""

from faserf_packaging.clients.gist_sync import (
    GistSyncClient,
    build_issueops_switch_contribution,
    redact_secrets,
)
from faserf_packaging.clients.graph_exchange import GraphExchangeClient
from faserf_packaging.clients.graph_intune import GraphIntuneClient
from faserf_packaging.clients.winget_client import (
    WingetClient,
    build_winget_export_json,
    compute_remote_installer_sha256,
)

__all__ = [
    "GistSyncClient",
    "GraphExchangeClient",
    "GraphIntuneClient",
    "WingetClient",
    "build_issueops_switch_contribution",
    "build_winget_export_json",
    "compute_remote_installer_sha256",
    "redact_secrets",
]
