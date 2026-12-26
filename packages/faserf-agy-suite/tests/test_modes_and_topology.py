"""Tests for IPv4 is_self fix, trailing slash relay hooks, grill-critical & ha-config scanners."""

from __future__ import annotations

import sys
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from hook_pre_invocation import _handle_relay_slash  # noqa: E402
from host_topology import _sanitize_aliases, is_self_target  # noqa: E402
from swarm_review_gates import build_decision_gate  # noqa: E402
from swarm_review_ha import scan_ha_config_repo  # noqa: E402


def test_ipv4_not_split_into_first_octet_alias() -> None:
    topo = {
        "agy_node": "dell",
        "self_aliases": ["198", "198.51.100.3", "dell", "dell-worker", "localhost"],
    }
    assert "198" not in _sanitize_aliases(topo["self_aliases"])
    assert is_self_target("198.51.100.2", topo=topo) is False
    assert is_self_target("198.51.100.1", topo=topo) is False
    assert is_self_target("198.51.100.3", topo=topo) is True
    assert is_self_target("dell", topo=topo) is True
    assert is_self_target("dell-alias", topo=topo, extra_targets=("198.51.100.3",)) is True


def test_trailing_relay_slash_command(monkeypatch) -> None:
    saved: list[dict] = []
    monkeypatch.setattr("hook_pre_invocation.save_config", lambda c: saved.append(c))
    cfg = {"modules": {"relay": {"mode": "off"}}}
    msg = _handle_relay_slash("Review my HA config please /relay-agx", cfg)
    assert msg is not None and "AGX" in msg
    assert cfg["modules"]["relay"]["mode"] == "agx"
    assert len(saved) == 1

    msg_off = _handle_relay_slash("switch back /relay-agx /relay-off", cfg)
    assert msg_off is not None and "disabled" in msg_off
    assert cfg["modules"]["relay"]["mode"] == "off"


def test_grill_critical_decision_gate() -> None:
    signals = {
        "bugs-logic-flow": {
            "hits": [
                "configuration.yaml:391: initial: wipes persisted helper state on restart: initial: false",
                "automations.yaml:691: redacted placeholder corrupts YAML/runtime: [REDACTED_SECRET]",
            ]
        },
        "docs-readme": {"hits": ["README.md:10: broken relative link: docs/missing.md"]},
    }
    gate = build_decision_gate(signals, "grill-critical")
    assert gate["requires_grill_me"] is True
    assert gate["critical_count"] == 2
    assert gate["safe_autofix_count"] == 1


def test_ha_config_static_scanner(tmp_path: Path) -> None:
    (tmp_path / "configuration.yaml").write_text(
        "shell_command:\n"
        "  missing_job: \"python3 /config/scripts/missing.py\"\n"
        "input_boolean:\n"
        "  urlaub_modus:\n"
        "    initial: false\n",
        encoding="utf-8",
    )
    (tmp_path / "automations.yaml").write_text(
        "- id: test_auto\n"
        "  triggers:\n"
        "    - trigger: state\n"
        "      entity_id: person.[REDACTED_SECRET]\n"
        "      to: 'home'\n"
        "  actions:\n"
        "    - action: script.notify\n"
        "      data:\n"
        "        ts: \"{{ '2026-01-01' | as_datetime }}\"\n",
        encoding="utf-8",
    )
    (tmp_path / "secrets.fake.yaml").write_text("known: 'x'\n", encoding="utf-8")
    buckets: dict[str, list[str]] = {
        "bugs-logic-flow": [],
        "ha-live-ops": [],
        "feature-parity": [],
        "ci-tests-coverage": [],
    }
    scan_ha_config_repo(tmp_path, buckets)
    assert any("missing.py" in h for h in buckets["feature-parity"])
    assert any("initial:" in h for h in buckets["bugs-logic-flow"])
    assert any("[REDACTED_SECRET]" in h for h in buckets["bugs-logic-flow"])
    assert any("as_datetime" in h for h in buckets["bugs-logic-flow"])
    assert any("not_from" in h for h in buckets["ha-live-ops"])
