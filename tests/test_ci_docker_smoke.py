"""Tests for scripts/ci_docker_smoke.py floating major tag generation."""

from __future__ import annotations

from scripts.ci_docker_smoke import compute_image_tags


def test_compute_image_tags_includes_floating_major_for_stable() -> None:
    tags = compute_image_tags("ghcr.io/faserf/cevlon-hub", "1.2.3", is_latest=True)
    assert tags == [
        "ghcr.io/faserf/cevlon-hub:1.2.3",
        "ghcr.io/faserf/cevlon-hub:1.2",
        "ghcr.io/faserf/cevlon-hub:1",
        "ghcr.io/faserf/cevlon-hub:v1",
        "ghcr.io/faserf/cevlon-hub:latest",
    ]


def test_compute_image_tags_skips_floating_major_for_prerelease() -> None:
    tags = compute_image_tags("ghcr.io/faserf/cevlon-hub", "1.2.3-rc.1")
    assert tags == ["ghcr.io/faserf/cevlon-hub:1.2.3-rc.1"]
