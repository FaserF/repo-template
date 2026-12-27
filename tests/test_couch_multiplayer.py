# SPDX-License-Identifier: MIT
"""Tests for centralized Couch Multiplayer HMAC tokens, seat isolation & APK resolution."""

from __future__ import annotations

import time

from faserf_addon_sdk.couch_multiplayer import (
    ROOM_CODE_ALPHABET,
    CouchRoomHub,
    ScopedRoomTokenSigner,
    build_join_bundle,
    resolve_latest_github_apk_url,
)


def test_scoped_token_roundtrip_and_security_guards() -> None:
    signer = ScopedRoomTokenSigner()
    room = signer.generate_room_code()
    assert len(room) == 5
    assert all(ch in ROOM_CODE_ALPHABET for ch in room)

    nonce = signer.generate_nonce()
    exp = int(time.time()) + 600
    tok = signer.sign(room, exp, "player_seat", nonce)
    claims = signer.verify(tok, room, expected_nonce=nonce)
    assert claims is not None
    assert claims.room_code == room
    assert claims.role_scope == "player_seat"

    assert signer.verify(tok, "ZZZZZ", expected_nonce=nonce) is None
    assert signer.verify(tok, room, now_epoch_sec=exp + 1, expected_nonce=nonce) is None
    assert signer.verify(tok, room, expected_nonce="rotated") is None
    assert signer.verify(tok.replace("player_seat", "host_stage"), room, expected_nonce=nonce) is None
    assert ScopedRoomTokenSigner().verify(tok, room, expected_nonce=nonce) is None


def test_room_hub_private_isolation_vip_gating_and_rate_limit() -> None:
    hub = CouchRoomHub(rate_limit_per_min=2)
    room = hub.create_room("wizard_digital", "host", interaction_mode="private_hand_or_move")
    tok = hub.issue_guest_token(room.room_code)
    assert hub.verify_guest_token(room.room_code, tok) is not None

    hub.claim_seat(room.room_code, "p1", "Alice")
    hub.claim_seat(room.room_code, "p2", "Bob")
    hub.claim_seat(room.room_code, "spec", "Viewer", requested_role="spectator")
    room.public_state = {"round": 3}
    room.private_seat_states = {"p1": {"hand": ["F12"]}, "p2": {"hand": ["W"]}}

    p1_view = hub.view_for_seat(room.room_code, "p1")
    tv_view = hub.view_for_seat(room.room_code, None)
    assert p1_view is not None and p1_view["privateSeatState"] == {"hand": ["F12"]}
    assert tv_view is not None and tv_view["privateSeatState"] == {}

    assert hub.authorize_action(room.room_code, "spec") == (False, "spectator_read_only")
    assert hub.authorize_action(room.room_code, "p1") == (True, "ok")
    assert hub.authorize_action(room.room_code, "p1") == (True, "ok")
    assert hub.authorize_action(room.room_code, "p1") == (False, "rate_limited")

    hub.rotate_room_nonce(room.room_code)
    assert hub.verify_guest_token(room.room_code, tok) is None


def test_vip_remote_mode_allows_only_first_vip_and_host() -> None:
    hub = CouchRoomHub()
    room = hub.create_room("sipdeck", "host", interaction_mode="vip_remote_and_spectator")
    vip = hub.claim_seat(room.room_code, "p1", "Alice")
    spec = hub.claim_seat(room.room_code, "p2", "Bob")
    assert vip.role == "vip_controller"
    assert spec.role == "spectator"
    assert hub.authorize_action(room.room_code, "p1") == (True, "ok")
    assert hub.authorize_action(room.room_code, "p2") == (False, "spectator_read_only")


def test_apk_resolution_and_join_bundle() -> None:
    release = {
        "assets": [
            {"name": "app-arm64.apk", "browser_download_url": "https://github.com/FaserF/smarthome-launcher/releases/download/v1/app-arm64.apk"},
            {"name": "app-universal.apk", "browser_download_url": "https://github.com/FaserF/smarthome-launcher/releases/download/v1/app-universal.apk"},
            {"name": "evil.apk", "browser_download_url": "https://evil.example/evil.apk"},
        ]
    }
    apk = resolve_latest_github_apk_url("FaserF/smarthome-launcher", release)
    assert apk.endswith("app-universal.apk")
    bundle = build_join_bundle("https://hub.example.org/", "ABC23", "tok123", 9999)
    assert bundle["webControllerUrl"].startswith("https://hub.example.org/?nexscore_room=ABC23&guest_token=tok123")
    assert bundle["nativeAppDeepLink"].startswith("faserf-app://nexscore?room=ABC23&guest_token=tok123")
