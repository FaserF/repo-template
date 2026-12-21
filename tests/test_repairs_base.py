"""Tests for centralized fixable auth_expired repair helpers in repairs_base."""

from __future__ import annotations

import sys
from pathlib import Path
from unittest.mock import MagicMock, patch

sys.path.insert(
    0,
    str(
        Path(__file__).resolve().parents[1] / "packages" / "faserf-ha-templates" / "src"
    ),
)

from faserf_ha_templates.repairs_base import async_create_auth_expired_issue


def test_async_create_auth_expired_issue_sets_fixable() -> None:
    """Centralized auth_expired repair helper must default to is_fixable=True."""
    hass = MagicMock()
    hass.loop = None
    mock_ir = MagicMock()
    mock_ir.IssueSeverity.WARNING = "warning"
    mock_ir.async_create_issue = MagicMock()

    with (
        patch.dict(
            "sys.modules", {"homeassistant.helpers": MagicMock(issue_registry=mock_ir)}
        ),
        patch.dict("sys.modules", {"homeassistant.helpers.issue_registry": mock_ir}),
    ):
        async_create_auth_expired_issue(
            hass,
            "my_integration",
            "entry-123",
            translation_placeholders={"store": "Epic"},
            data={"error": "Expired"},
        )

    mock_ir.async_create_issue.assert_called_once()
    kwargs = mock_ir.async_create_issue.call_args.kwargs
    assert kwargs["is_fixable"] is True
    assert kwargs["is_persistent"] is True
    assert kwargs["data"]["entry_id"] == "entry-123"
    assert kwargs["data"]["domain"] == "my_integration"
    assert kwargs["data"]["error"] == "Expired"
