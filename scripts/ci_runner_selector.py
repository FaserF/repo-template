#!/usr/bin/env python3
"""Smart GitHub Actions runner selector with private-pool capacity gating.

Prefers GitHub-hosted runners (`ubuntu-latest`) for public repos. Falls back to
`["self-hosted", "linux"]` (or `+ "heavy"`) ONLY when GitHub-hosted runners are
congested AND at least one matching self-hosted runner is online and idle.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from dataclasses import dataclass

try:
    from scripts.ci_github_ops import (
        RunnerPressure,
        SelfHostedCapacity,
        fetch_runner_pressure,
        fetch_self_hosted_capacity,
    )
except ImportError:
    from ci_github_ops import (  # type: ignore[import-not-found,no-redef]
        RunnerPressure,
        SelfHostedCapacity,
        fetch_runner_pressure,
        fetch_self_hosted_capacity,
    )

__version__ = "12.6.10"

UBUNTU_LATEST = "ubuntu-latest"
SELF_HOSTED_LINUX = ["self-hosted", "linux"]
SELF_HOSTED_HEAVY = ["self-hosted", "linux", "heavy"]


@dataclass(frozen=True)
class RunnerDecision:
    runner: str | list[str]
    reason: str

    @property
    def runner_json(self) -> str:
        return json.dumps(self.runner)


def _truthy(val: str | None) -> bool:
    return (val or "").strip().lower() in {"1", "true", "yes"}


def _self_hosted_labels(*, heavy: bool, routing_v2: bool) -> list[str]:
    return SELF_HOSTED_HEAVY.copy() if (heavy and routing_v2) else SELF_HOSTED_LINUX.copy()


def select_runner(
    *,
    requested: str = "auto",
    is_private: bool = False,
    event_name: str = "",
    use_github_runners: str = "",
    force_self_hosted: str = "",
    use_self_hosted: str = "",
    routing_v2: bool = False,
    heavy: bool = False,
    prefer_private_heavy: bool = False,
    gh_busy_threshold: int = 14,
    gh_queued_threshold: int = 3,
    pressure: RunnerPressure | None = None,
    capacity: SelfHostedCapacity | None = None,
) -> RunnerDecision:
    """Decide runner target strictly respecting private-pool idle capacity."""
    req = (requested or "auto").strip().lower()
    if req == UBUNTU_LATEST:
        return RunnerDecision(UBUNTU_LATEST, "explicit ubuntu-latest")

    labels = _self_hosted_labels(heavy=heavy, routing_v2=routing_v2)
    if req == "self-hosted":
        return RunnerDecision(labels, "explicit self-hosted")

    want_private_default = (
        event_name == "schedule"
        or (is_private and use_github_runners.strip().lower() != "true")
        or _truthy(force_self_hosted)
        or _truthy(use_self_hosted)
        or use_github_runners.strip().lower() == "false"
    )
    prefer_heavy_only = heavy and prefer_private_heavy and not want_private_default
    if want_private_default or prefer_heavy_only:
        if capacity is not None and capacity.available:
            if capacity.matching_idle > 0:
                return RunnerDecision(
                    labels,
                    f"private default (self-hosted idle={capacity.matching_idle}/{capacity.online})",
                )
            return RunnerDecision(
                UBUNTU_LATEST,
                f"private pool full/offline (idle={capacity.matching_idle}/{capacity.online}); keeping ubuntu-latest",
            )
        if prefer_heavy_only:
            return RunnerDecision(
                UBUNTU_LATEST,
                "public heavy prefer-private skipped (capacity API unavailable); keeping ubuntu-latest",
            )
        return RunnerDecision(labels, "private/schedule default (capacity API unavailable)")

    # Public repo `auto` mode: only fall back when BOTH GitHub is congested AND private is idle.
    if pressure is None or not pressure.available:
        return RunnerDecision(UBUNTU_LATEST, "public auto (pressure API unavailable)")

    gh_congested = (
        pressure.queued >= gh_queued_threshold
        or pressure.in_progress >= gh_busy_threshold
    )
    if not gh_congested:
        return RunnerDecision(
            UBUNTU_LATEST,
            f"github-hosted healthy (queued={pressure.queued}, active={pressure.in_progress})",
        )

    if capacity is None or not capacity.available:
        return RunnerDecision(
            UBUNTU_LATEST,
            f"github congested (q={pressure.queued}, a={pressure.in_progress}) but private capacity unknown",
        )

    if capacity.matching_idle > 0:
        return RunnerDecision(
            labels,
            f"fallback to self-hosted (gh q={pressure.queued}/a={pressure.in_progress}, private idle={capacity.matching_idle}/{capacity.online})",
        )

    return RunnerDecision(
        UBUNTU_LATEST,
        f"both congested (gh q={pressure.queued}/a={pressure.in_progress}, private idle={capacity.matching_idle}/{capacity.online}); keeping ubuntu-latest",
    )


def _write_output(path: str, pairs: dict[str, str]) -> None:
    if not path:
        return
    with open(path, "a", encoding="utf-8") as fh:
        for key, value in pairs.items():
            fh.write(f"{key}={value}\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    parser.add_argument("--requested", default=os.environ.get("INPUT_RUNNER", "auto"))
    parser.add_argument("--heavy", action="store_true")
    parser.add_argument("--prefer-private-heavy", action="store_true")
    parser.add_argument("--gh-busy-threshold", type=int, default=14)
    parser.add_argument("--gh-queued-threshold", type=int, default=3)
    parser.add_argument("--github-output", default=os.environ.get("GITHUB_OUTPUT", ""))
    args = parser.parse_args(argv)

    is_private = _truthy(os.environ.get("REPO_PRIVATE"))
    event_name = os.environ.get("GITHUB_EVENT_NAME", "")
    use_gh = os.environ.get("USE_GITHUB_RUNNERS", "")
    force_sh = os.environ.get("FORCE_SELF_HOSTED_RUNNER", "")
    use_sh = os.environ.get("USE_SELF_HOSTED_RUNNERS", "")
    routing_v2 = _truthy(os.environ.get("RUNNER_ROUTING_V2"))
    prefer_private_heavy = args.prefer_private_heavy or _truthy(os.environ.get("PREFER_PRIVATE_HEAVY"))

    req = (args.requested or "auto").strip().lower()
    want_private_default = (
        event_name == "schedule"
        or (is_private and use_gh.strip().lower() != "true")
        or _truthy(force_sh)
        or _truthy(use_sh)
        or use_gh.strip().lower() == "false"
    )
    labels_tuple = ("self-hosted", "linux", "heavy") if (args.heavy and routing_v2) else ("self-hosted", "linux")
    heavy_labels_tuple = ("self-hosted", "linux", "heavy") if routing_v2 else ("self-hosted", "linux")

    pressure: RunnerPressure | None = None
    capacity: SelfHostedCapacity | None = None
    if req == "auto":
        if want_private_default or prefer_private_heavy:
            capacity = fetch_self_hosted_capacity(args.repo, required_labels=heavy_labels_tuple if prefer_private_heavy else labels_tuple)
        if not want_private_default:
            pressure = fetch_runner_pressure(args.repo)
            if capacity is None and pressure.available and (
                pressure.queued >= args.gh_queued_threshold
                or pressure.in_progress >= args.gh_busy_threshold
            ):
                capacity = fetch_self_hosted_capacity(args.repo, required_labels=labels_tuple)

    decision = select_runner(
        requested=args.requested,
        is_private=is_private,
        event_name=event_name,
        use_github_runners=use_gh,
        force_self_hosted=force_sh,
        use_self_hosted=use_sh,
        routing_v2=routing_v2,
        heavy=args.heavy,
        prefer_private_heavy=prefer_private_heavy,
        gh_busy_threshold=args.gh_busy_threshold,
        gh_queued_threshold=args.gh_queued_threshold,
        pressure=pressure,
        capacity=capacity,
    )
    heavy_decision = (
        select_runner(
            requested=args.requested,
            is_private=is_private,
            event_name=event_name,
            use_github_runners=use_gh,
            force_self_hosted=force_sh,
            use_self_hosted=use_sh,
            routing_v2=routing_v2,
            heavy=True,
            prefer_private_heavy=prefer_private_heavy,
            gh_busy_threshold=args.gh_busy_threshold,
            gh_queued_threshold=args.gh_queued_threshold,
            pressure=pressure,
            capacity=capacity,
        )
        if not args.heavy
        else decision
    )
    _write_output(
        args.github_output,
        {
            "runner_json": decision.runner_json,
            "heavy_runner_json": heavy_decision.runner_json,
            "runner_reason": decision.reason,
        },
    )
    print(f"runner={decision.runner_json} ({decision.reason})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
