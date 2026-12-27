# SPDX-License-Identifier: MIT
"""Centralized Jackbox-style Couch Multiplayer room hub, HMAC tokens & GitHub APK resolver.

Wire-compatible 1:1 with Kotlin `de.faserf.mesh.couch.ScopedRoomTokenSigner`:
`v1.<roomCode>.<expiresEpochSec>.<roleScope>.<nonce>.<hmacBase64Url>`
"""

from __future__ import annotations

import base64
import hashlib
import hmac
import re
import secrets
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Any
from urllib.parse import quote, urlparse

ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
ROOM_CODE_LENGTH = 5
MIN_SECRET_BYTES = 16
TRUSTED_GITHUB_HOSTS = frozenset(
    {
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    }
)
_OWNER_REPO_RE = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
VALID_ROLES = frozenset({"host_stage", "vip_controller", "player_seat", "spectator"})
VALID_MODES = frozenset({"private_hand_or_move", "vip_remote_and_spectator"})


@dataclass(frozen=True)
class ScopedTokenClaims:
    room_code: str
    expires_epoch_sec: int
    role_scope: str
    nonce: str
    hmac_base64_url: str


class ScopedRoomTokenSigner:
    """Constant-time HMAC-SHA256 signer/verifier scoped strictly to one room code."""

    def __init__(self, secret: bytes | str | None = None) -> None:
        if secret is None:
            raw = secrets.token_bytes(32)
        elif isinstance(secret, str):
            raw = secret.encode("utf-8")
        else:
            raw = bytes(secret)
        if len(raw) < MIN_SECRET_BYTES:
            raise ValueError(f"HMAC secret must be at least {MIN_SECRET_BYTES} bytes")
        self._secret = raw

    @staticmethod
    def generate_room_code() -> str:
        return "".join(secrets.choice(ROOM_CODE_ALPHABET) for _ in range(ROOM_CODE_LENGTH))

    @staticmethod
    def generate_nonce(nbytes: int = 12) -> str:
        return base64.urlsafe_b64encode(secrets.token_bytes(max(8, nbytes))).rstrip(b"=").decode("ascii")

    def _mac_bytes(self, message: str) -> bytes:
        return hmac.new(self._secret, message.encode("utf-8"), hashlib.sha256).digest()

    def sign(
        self,
        room_code: str,
        expires_epoch_sec: int,
        role_scope: str = "player_seat",
        nonce: str | None = None,
    ) -> str:
        clean_room = room_code.strip().upper()
        if not clean_room or "." in clean_room:
            raise ValueError("Invalid room_code")
        if role_scope not in VALID_ROLES:
            raise ValueError(f"Invalid role_scope: {role_scope}")
        tok_nonce = nonce or self.generate_nonce()
        if not tok_nonce or "." in tok_nonce:
            raise ValueError("Invalid nonce")
        msg = f"{clean_room}.{int(expires_epoch_sec)}.{role_scope}.{tok_nonce}"
        sig = base64.urlsafe_b64encode(self._mac_bytes(msg)).rstrip(b"=").decode("ascii")
        return f"v1.{msg}.{sig}"

    def verify(
        self,
        token: str,
        expected_room_code: str,
        now_epoch_sec: int | None = None,
        expected_nonce: str | None = None,
    ) -> ScopedTokenClaims | None:
        if not token or not token.startswith("v1."):
            return None
        parts = token[3:].split(".")
        if len(parts) != 5:
            return None
        room_code, exp_str, role_scope, nonce, provided_sig = parts
        if room_code != expected_room_code.strip().upper():
            return None
        if role_scope not in VALID_ROLES or not nonce or not provided_sig:
            return None
        try:
            expires_epoch = int(exp_str)
        except ValueError:
            return None
        now_ts = int(time.time()) if now_epoch_sec is None else int(now_epoch_sec)
        if expires_epoch < now_ts:
            return None
        if expected_nonce is not None and not hmac.compare_digest(nonce, expected_nonce):
            return None
        msg = f"{room_code}.{exp_str}.{role_scope}.{nonce}"
        expected_bytes = self._mac_bytes(msg)
        pad = "=" * (-len(provided_sig) % 4)
        try:
            provided_bytes = base64.urlsafe_b64decode((provided_sig + pad).encode("ascii"))
        except Exception:
            return None
        if not hmac.compare_digest(provided_bytes, expected_bytes):
            return None
        return ScopedTokenClaims(room_code, expires_epoch, role_scope, nonce, provided_sig)


def build_join_bundle(
    hub_base_url: str,
    room_code: str,
    guest_token: str,
    expires_epoch_sec: int,
    owner_repo: str = "FaserF/smarthome-launcher",
    app_scheme: str = "faserf-app",
) -> dict[str, Any]:
    clean_room = room_code.strip().upper()
    base = hub_base_url.strip().rstrip("/")
    enc_room = quote(clean_room, safe="")
    enc_tok = quote(guest_token.strip(), safe="")
    return {
        "roomCode": clean_room,
        "webControllerUrl": f"{base}/?nexscore_room={enc_room}&guest_token={enc_tok}",
        "nativeAppDeepLink": f"{app_scheme}://nexscore?room={enc_room}&guest_token={enc_tok}",
        "latestAndroidApkUrl": resolve_latest_github_apk_url(owner_repo),
        "expiresEpochSec": int(expires_epoch_sec),
    }


def resolve_latest_github_apk_url(
    owner_repo: str,
    release_json: dict[str, Any] | None = None,
) -> str:
    clean = owner_repo.strip().strip("/")
    if not _OWNER_REPO_RE.match(clean):
        raise ValueError(f"Invalid GitHub owner/repo: {owner_repo}")
    fallback = f"https://github.com/{clean}/releases/latest"
    if not isinstance(release_json, dict):
        return fallback
    assets = release_json.get("assets") or []
    apks: list[tuple[int, str]] = []
    for asset in assets:
        if not isinstance(asset, dict):
            continue
        name = str(asset.get("name") or "").lower()
        url = str(asset.get("browser_download_url") or "").strip()
        if not name.endswith(".apk") or not url:
            continue
        parsed = urlparse(url)
        if parsed.scheme != "https" or parsed.hostname not in TRUSTED_GITHUB_HOSTS:
            continue
        if parsed.hostname == "github.com" and not parsed.path.lower().startswith(f"/{clean.lower()}/"):
            continue
        priority = 0
        if "universal" in name:
            priority = 3
        elif "arm64" in name:
            priority = 2
        elif "standard" in name or "release" in name:
            priority = 1
        apks.append((priority, url))
    if not apks:
        return fallback
    apks.sort(key=lambda item: item[0], reverse=True)
    return apks[0][1]


@dataclass
class CouchSeat:
    seat_id: str
    display_name: str
    role: str = "player_seat"
    connected: bool = True
    avatar_color: str = "#7C3AED"
    emoji: str = "🎮"

    def to_dict(self) -> dict[str, Any]:
        return {
            "seatId": self.seat_id,
            "displayName": self.display_name,
            "role": self.role,
            "connected": self.connected,
            "avatarColor": self.avatar_color,
            "emoji": self.emoji,
        }


@dataclass
class CouchRoomState:
    room_code: str
    game_id: str
    interaction_mode: str
    host_id: str
    nonce: str
    expires_epoch_sec: int
    seats: dict[str, CouchSeat] = field(default_factory=dict)
    public_state: dict[str, Any] = field(default_factory=dict)
    private_seat_states: dict[str, dict[str, Any]] = field(default_factory=dict)
    action_times: dict[str, deque[float]] = field(default_factory=dict)


class CouchRoomHub:
    """In-memory Jackbox-style room hub with seat isolation, VIP gating & rate limiting."""

    def __init__(
        self,
        signer: ScopedRoomTokenSigner | None = None,
        rate_limit_per_min: int = 30,
        default_ttl_sec: int = 14_400,
    ) -> None:
        self.signer = signer or ScopedRoomTokenSigner()
        self.rate_limit_per_min = max(1, int(rate_limit_per_min))
        self.default_ttl_sec = max(60, int(default_ttl_sec))
        self._rooms: dict[str, CouchRoomState] = {}

    def create_room(
        self,
        game_id: str,
        host_id: str,
        interaction_mode: str = "private_hand_or_move",
        ttl_sec: int | None = None,
    ) -> CouchRoomState:
        mode = interaction_mode if interaction_mode in VALID_MODES else "vip_remote_and_spectator"
        code = self.signer.generate_room_code()
        while code in self._rooms:
            code = self.signer.generate_room_code()
        now = int(time.time())
        room = CouchRoomState(
            room_code=code,
            game_id=game_id,
            interaction_mode=mode,
            host_id=host_id,
            nonce=self.signer.generate_nonce(),
            expires_epoch_sec=now + (ttl_sec or self.default_ttl_sec),
        )
        room.seats[host_id] = CouchSeat(seat_id=host_id, display_name="Host TV", role="host_stage", emoji="📺")
        self._rooms[code] = room
        return room

    def get_room(self, room_code: str) -> CouchRoomState | None:
        code = room_code.strip().upper()
        room = self._rooms.get(code)
        if room and room.expires_epoch_sec < int(time.time()):
            self._rooms.pop(code, None)
            return None
        return room

    def issue_guest_token(self, room_code: str, role_scope: str = "player_seat") -> str:
        room = self.get_room(room_code)
        if room is None:
            raise KeyError("room_not_found")
        return self.signer.sign(room.room_code, room.expires_epoch_sec, role_scope, room.nonce)

    def rotate_room_nonce(self, room_code: str) -> str:
        room = self.get_room(room_code)
        if room is None:
            raise KeyError("room_not_found")
        room.nonce = self.signer.generate_nonce()
        return room.nonce

    def verify_guest_token(self, room_code: str, token: str) -> ScopedTokenClaims | None:
        room = self.get_room(room_code)
        if room is None:
            return None
        return self.signer.verify(token, room.room_code, expected_nonce=room.nonce)

    def claim_seat(
        self,
        room_code: str,
        seat_id: str,
        display_name: str,
        avatar_color: str = "#7C3AED",
        emoji: str = "🎮",
        requested_role: str = "player_seat",
    ) -> CouchSeat:
        room = self.get_room(room_code)
        if room is None:
            raise KeyError("room_not_found")
        role = requested_role if requested_role in VALID_ROLES and requested_role != "host_stage" else "player_seat"
        has_vip = any(s.role == "vip_controller" for s in room.seats.values())
        if room.interaction_mode == "vip_remote_and_spectator":
            role = "vip_controller" if not has_vip else "spectator"
        seat = CouchSeat(
            seat_id=seat_id,
            display_name=display_name.strip()[:48] or "Player",
            role=role,
            connected=True,
            avatar_color=avatar_color,
            emoji=emoji,
        )
        room.seats[seat_id] = seat
        return seat

    def authorize_action(self, room_code: str, seat_id: str) -> tuple[bool, str]:
        room = self.get_room(room_code)
        if room is None:
            return False, "room_not_found"
        seat = room.seats.get(seat_id)
        if seat is None:
            return False, "seat_not_found"
        if room.interaction_mode == "vip_remote_and_spectator":
            if seat.role not in {"host_stage", "vip_controller"}:
                return False, "spectator_read_only"
        elif seat.role == "spectator":
            return False, "spectator_read_only"
        now = time.monotonic()
        bucket = room.action_times.setdefault(seat_id, deque())
        while bucket and now - bucket[0] > 60.0:
            bucket.popleft()
        if len(bucket) >= self.rate_limit_per_min:
            return False, "rate_limited"
        bucket.append(now)
        return True, "ok"

    def view_for_seat(self, room_code: str, seat_id: str | None) -> dict[str, Any] | None:
        room = self.get_room(room_code)
        if room is None:
            return None
        private_state = room.private_seat_states.get(seat_id, {}) if seat_id else {}
        return {
            "roomCode": room.room_code,
            "gameId": room.game_id,
            "interactionMode": room.interaction_mode,
            "seats": [s.to_dict() for s in room.seats.values()],
            "publicState": dict(room.public_state),
            "privateSeatState": dict(private_state),
        }

    def close_room(self, room_code: str) -> bool:
        return self._rooms.pop(room_code.strip().upper(), None) is not None
