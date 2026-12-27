"""Unit tests for faserf_ha_templates.device_identity and addon lifecycle helpers."""

from __future__ import annotations

from types import SimpleNamespace

from faserf_ha_templates.device_identity import (
    CONNECTION_NETWORK_MAC,
    RouterPeerBridge,
    build_merged_device_info,
    format_instance_title,
    mac_connection,
    normalize_mac,
    should_upgrade_legacy_title,
)


def test_normalize_mac_and_connection() -> None:
    assert normalize_mac("AA-BB-CC-DD-EE-FF") == "aa:bb:cc:dd:ee:ff"
    assert normalize_mac("0070.0742.7c18") == "00:70:07:42:7c:18"
    assert normalize_mac("invalid") is None
    assert normalize_mac(None) is None
    assert mac_connection("AA:BB:CC:DD:EE:FF") == (
        CONNECTION_NETWORK_MAC,
        "aa:bb:cc:dd:ee:ff",
    )


def test_build_merged_device_info_attaches_normalized_macs() -> None:
    info = build_merged_device_info(
        domain="tasmota_fwupdate",
        identifier="abc123",
        name="Steckdose",
        mac="80-7D-3A-7C-95-FA",
        macs=["80:7d:3a:7c:95:fa", "invalid"],
    )
    assert info["connections"] == {("mac", "80:7d:3a:7c:95:fa")}
    assert info["identifiers"] == {("tasmota_fwupdate", "abc123")}


def test_format_instance_title_precedence() -> None:
    assert (
        format_instance_title(
            "ShieldDNS",
            host="dns.tailnet.fabiseitz.de:443",
            custom_name="My Custom DNS",
        )
        == "My Custom DNS"
    )
    assert (
        format_instance_title(
            "ShieldDNS",
            host="dns.tailnet.fabiseitz.de:443",
            force_suffix=True,
        )
        == "ShieldDNS (dns)"
    )
    assert (
        format_instance_title(
            "ShieldDNS",
            addon_slug="605cee21_shielddns",
            host="shieldha.tailnet.fabiseitz.de:443",
        )
        == "ShieldDNS (Add-on · shieldha)"
    )
    assert (
        format_instance_title("Paseo", addon_slug="605cee21_paseo-edge")
        == "Paseo (Edge Add-on)"
    )
    assert format_instance_title("ShieldDNS") == "ShieldDNS"


def test_should_upgrade_legacy_title() -> None:
    assert should_upgrade_legacy_title("ShieldDNS", "ShieldDNS", "ShieldDNS (dns)")
    assert should_upgrade_legacy_title("", "ShieldDNS", "ShieldDNS (dns)")
    assert not should_upgrade_legacy_title(
        "My DNS", "ShieldDNS", "ShieldDNS (dns)"
    )
    assert not should_upgrade_legacy_title(
        "ShieldDNS (dns)", "ShieldDNS", "ShieldDNS (dns)"
    )


def test_router_peer_bridge_coordination() -> None:
    hass = SimpleNamespace(data={})
    RouterPeerBridge.publish(
        hass,
        domain="openwrt",
        entry_id="ow1",
        role="primary_lan_tracker",
        macs={"00:70:07:42:7C:18"},
        hostnames={"00:70:07:42:7c:18": "shellypro3em"},
    )
    RouterPeerBridge.publish(
        hass,
        domain="speedport",
        entry_id="sp1",
        role="wan_peer",
        hostnames={"00:22:61:e2:fd:74": "medion-nas"},
    )
    assert RouterPeerBridge.is_mac_owned_by_primary(
        hass, "00-70-07-42-7c-18", exclude_domain="speedport"
    )
    assert not RouterPeerBridge.is_mac_owned_by_primary(
        hass, "00:22:61:e2:fd:74", exclude_domain="speedport"
    )
    assert (
        RouterPeerBridge.resolve_hostname(
            hass, "00:22:61:e2:fd:74", exclude_domain="openwrt"
        )
        == "medion-nas"
    )
    RouterPeerBridge.unregister(hass, "openwrt", "ow1")
    assert not RouterPeerBridge.is_mac_owned_by_primary(
        hass, "00:70:07:42:7c:18", exclude_domain="speedport"
    )
