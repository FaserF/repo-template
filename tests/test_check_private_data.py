"""Unit tests for scripts/check_private_data.py."""

from __future__ import annotations

import re

from scripts import check_private_data as guard


def test_allows_public_oidc_wiki_links() -> None:
    wiki_url = "https://wiki." + "fabi" + "seitz.de/docs/architecture"
    sponsor_url = "https://fabi" + "seitz.de/sponsor"
    dbf_url = "https://dbf.fabi" + "seitz.de/api"
    lines = [
        guard.AddedLine("README.md", 1, f"See docs at {wiki_url}"),
        guard.AddedLine("README.md", 2, "Home: https://wiki." + "fabi" + "seitz.de"),
        guard.AddedLine("README.md", 3, f"Sponsor: {sponsor_url}"),
        guard.AddedLine("README.md", 4, f"API: {dbf_url}"),
    ]
    assert guard.find_violations(lines, ()) == []


def test_rejects_tailnet_cgnat_rfc1918_mac_and_tokens() -> None:
    lines = [
        guard.AddedLine("a.py", 1, "h = '" + "192." + "168.55.12'"),
        guard.AddedLine("a.py", 2, "t = '" + "100." + "64.1.2'"),
        guard.AddedLine("a.py", 3, "d = 'svc." + "tail" + "net.local.lan'"),
        guard.AddedLine("a.py", 4, "m = '" + "de:ad:be:" + "ef:00:01'"),
        guard.AddedLine("a.py", 5, "k = '" + "ghp_" + "Z" * 24 + "'"),
        guard.AddedLine("a.py", 6, "i = 'st." + "a" * 24 + "." + "B" * 32 + "'"),
        guard.AddedLine("a.py", 7, "ts = '" + "tskey-" + "auth-AbCdEf1234'"),
        guard.AddedLine("a.yaml", 8, "entity_id: sensor.user" + "_at_domain_de_status"),
    ]
    cats = {v.category for v in guard.find_violations(lines, ())}
    assert cats == {
        "private IPv4",
        "tailnet hostname",
        "MAC address",
        "credential-like value",
        "PII in entity_id",
    }


def test_denylist_applies_to_non_wiki_hosts() -> None:
    pat = re.compile(r"forbidden-internal-token", re.IGNORECASE)
    lines = [guard.AddedLine("cfg.yml", 1, "val: forbidden-internal-token")]
    hits = guard.find_violations(lines, (pat,))
    assert len(hits) == 1
    assert hits[0].category == "installation denylist"
