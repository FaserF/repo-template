"""Unit tests for ci_runner_selector, ci_github_ops, and ci_docker_smoke."""

from __future__ import annotations

from scripts import ci_docker_smoke, ci_github_ops, ci_runner_selector


def test_public_auto_prefers_ubuntu_when_healthy() -> None:
    d = ci_runner_selector.select_runner(
        requested="auto",
        is_private=False,
        pressure=ci_github_ops.RunnerPressure(queued=1, in_progress=5, available=True),
        capacity=ci_github_ops.SelfHostedCapacity(online=2, idle=2, busy=0, matching_idle=2, available=True),
    )
    assert d.runner == "ubuntu-latest"


def test_public_auto_falls_back_only_when_gh_congested_and_private_idle() -> None:
    congested = ci_github_ops.RunnerPressure(queued=4, in_progress=8, available=True)
    idle = ci_github_ops.SelfHostedCapacity(online=2, idle=1, busy=1, matching_idle=1, available=True)
    full = ci_github_ops.SelfHostedCapacity(online=2, idle=0, busy=2, matching_idle=0, available=True)

    d_fallback = ci_runner_selector.select_runner(
        requested="auto",
        is_private=False,
        pressure=congested,
        capacity=idle,
    )
    assert d_fallback.runner == ["self-hosted", "linux"]

    d_stay = ci_runner_selector.select_runner(
        requested="auto",
        is_private=False,
        pressure=congested,
        capacity=full,
    )
    assert d_stay.runner == "ubuntu-latest"


def test_private_default_respects_full_pool() -> None:
    full = ci_github_ops.SelfHostedCapacity(online=1, idle=0, busy=1, matching_idle=0, available=True)
    d = ci_runner_selector.select_runner(
        requested="auto",
        is_private=True,
        use_github_runners="false",
        capacity=full,
    )
    assert d.runner == "ubuntu-latest"

    idle = ci_github_ops.SelfHostedCapacity(online=1, idle=1, busy=0, matching_idle=1, available=True)
    d2 = ci_runner_selector.select_runner(
        requested="auto",
        is_private=True,
        use_github_runners="false",
        capacity=idle,
        heavy=True,
        routing_v2=True,
    )
    assert d2.runner == ["self-hosted", "linux", "heavy"]


def test_prefer_private_heavy_uses_idle_private_or_falls_back() -> None:
    idle = ci_github_ops.SelfHostedCapacity(online=1, idle=1, busy=0, matching_idle=1, available=True)
    full = ci_github_ops.SelfHostedCapacity(online=1, idle=0, busy=1, matching_idle=0, available=True)
    d_idle = ci_runner_selector.select_runner(
        requested="auto",
        is_private=False,
        heavy=True,
        prefer_private_heavy=True,
        routing_v2=True,
        capacity=idle,
    )
    assert d_idle.runner == ["self-hosted", "linux", "heavy"]
    d_full = ci_runner_selector.select_runner(
        requested="auto",
        is_private=False,
        heavy=True,
        prefer_private_heavy=True,
        routing_v2=True,
        capacity=full,
    )
    assert d_full.runner == "ubuntu-latest"
    d_non_heavy = ci_runner_selector.select_runner(
        requested="auto",
        is_private=False,
        heavy=False,
        prefer_private_heavy=True,
        capacity=idle,
    )
    assert d_non_heavy.runner == "ubuntu-latest"


def test_public_prefer_private_heavy_unknown_capacity_stays_ubuntu() -> None:
    d_pub = ci_runner_selector.select_runner(
        requested="auto",
        is_private=False,
        heavy=True,
        prefer_private_heavy=True,
        routing_v2=True,
        capacity=None,
    )
    assert d_pub.runner == "ubuntu-latest"

    d_pub_unavail = ci_runner_selector.select_runner(
        requested="auto",
        is_private=False,
        heavy=True,
        prefer_private_heavy=True,
        capacity=ci_github_ops.SelfHostedCapacity(online=0, idle=0, busy=0, matching_idle=0, available=False),
    )
    assert d_pub_unavail.runner == "ubuntu-latest"

    d_priv = ci_runner_selector.select_runner(
        requested="auto",
        is_private=True,
        use_github_runners="false",
        capacity=None,
    )
    assert d_priv.runner == ["self-hosted", "linux"]


def test_explicit_runner_override() -> None:
    assert ci_runner_selector.select_runner(requested="ubuntu-latest", is_private=True).runner == "ubuntu-latest"
    assert ci_runner_selector.select_runner(requested="self-hosted", is_private=False).runner == ["self-hosted", "linux"]


def test_summarize_runners_payload_filters_labels() -> None:
    cap = ci_github_ops.summarize_runners_payload(
        {
            "runners": [
                {"status": "online", "busy": False, "labels": [{"name": "self-hosted"}, {"name": "linux"}]},
                {"status": "online", "busy": True, "labels": [{"name": "self-hosted"}, {"name": "linux"}, {"name": "heavy"}]},
                {"status": "offline", "busy": False, "labels": [{"name": "self-hosted"}, {"name": "linux"}, {"name": "heavy"}]},
            ]
        },
        required_labels=("self-hosted", "linux", "heavy"),
    )
    assert cap.online == 2
    assert cap.idle == 1
    assert cap.busy == 1
    assert cap.matching_idle == 0


def test_compute_image_tags_semver_and_branch() -> None:
    assert ci_docker_smoke.compute_image_tags(
        "ghcr.io/faserf/cevlon-hub",
        "v0.9.0",
        release_type="stable",
        is_latest=True,
    ) == [
        "ghcr.io/faserf/cevlon-hub:0.9.0",
        "ghcr.io/faserf/cevlon-hub:0.9",
        "ghcr.io/faserf/cevlon-hub:0",
        "ghcr.io/faserf/cevlon-hub:v0",
        "ghcr.io/faserf/cevlon-hub:stable",
        "ghcr.io/faserf/cevlon-hub:latest",
    ]
    assert ci_docker_smoke.compute_image_tags(
        "ghcr.io/faserf/cevlon-hub",
        "main",
        release_type="",
        is_latest=True,
    ) == [
        "ghcr.io/faserf/cevlon-hub:main",
        "ghcr.io/faserf/cevlon-hub:latest",
    ]
