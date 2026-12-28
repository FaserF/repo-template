"""CLI-only TelDrive authentication, rclone config writer, and BotFather bootstrapper."""

from __future__ import annotations

import asyncio
import configparser
import getpass
import json
import os
import re
import secrets
import shutil
import subprocess
import tempfile
import time
from pathlib import Path
from typing import Any

from faserf_backup.teldrive_client import TelDriveApiError, TelDriveClient

_BOT_TOKEN_RE = re.compile(r"\b(\d{6,15}:[A-Za-z0-9_-]{30,50})\b")


def _print_ascii_qr(data: str) -> None:
    try:
        import qrcode  # type: ignore[import-untyped]
    except ImportError:
        print(f"QR URL (install 'faserf-backup[telegram]' for ASCII QR): {data}")
        return
    qr = qrcode.QRCode(border=1)
    qr.add_data(data)
    qr.make(fit=True)
    qr.print_ascii(invert=True)


def _write_private_file(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(f".{path.name}.tmp")
    tmp.write_text(content, encoding="utf-8")
    os.chmod(tmp, 0o600)
    tmp.replace(path)
    os.chmod(path, 0o600)


def _obscure_secret(rclone_binary: str, value: str) -> str:
    proc = subprocess.run(
        [rclone_binary, "obscure", value],
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
        timeout=30,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"rclone obscure failed: {proc.stderr.strip()}")
    return proc.stdout.strip()


def write_rclone_teldrive_config(
    rclone_conf_path: Path,
    *,
    teldrive_url: str,
    api_key: str,
    rclone_binary: str = "rclone-teldrive",
    chunk_size: str = "256M",
    upload_concurrency: int = 2,
    crypt_remote_name: str = "telegram_crypt",
    raw_remote_name: str = "teldrive_raw",
    crypt_subdir: str = "encrypted",
) -> Path:
    """Write or update dedicated rclone-teldrive.conf with zero-knowledge crypt remote."""
    parser = configparser.ConfigParser(interpolation=None)
    if rclone_conf_path.is_file():
        parser.read(rclone_conf_path, encoding="utf-8")

    if raw_remote_name not in parser:
        parser.add_section(raw_remote_name)
    parser[raw_remote_name]["type"] = "teldrive"
    parser[raw_remote_name]["api_host"] = teldrive_url.rstrip("/")
    parser[raw_remote_name]["api_key"] = api_key
    parser[raw_remote_name]["chunk_size"] = chunk_size
    parser[raw_remote_name]["upload_concurrency"] = str(upload_concurrency)
    parser[raw_remote_name]["page_size"] = "200"

    if crypt_remote_name not in parser:
        pass_plain = secrets.token_urlsafe(32)
        salt_plain = secrets.token_urlsafe(32)
        pass_obs = _obscure_secret(rclone_binary, pass_plain)
        salt_obs = _obscure_secret(rclone_binary, salt_plain)
        parser.add_section(crypt_remote_name)
        parser[crypt_remote_name]["type"] = "crypt"
        parser[crypt_remote_name]["remote"] = f"{raw_remote_name}:{crypt_subdir}"
        parser[crypt_remote_name]["filename_encryption"] = "obfuscate"
        parser[crypt_remote_name]["directory_name_encryption"] = "true"
        parser[crypt_remote_name]["password"] = pass_obs
        parser[crypt_remote_name]["password2"] = salt_obs
        recovery_path = rclone_conf_path.with_name("telegram_encryption_key.txt")
        _write_private_file(
            recovery_path,
            f"TELEGRAM_CRYPT_PASSWORD={pass_plain}\nTELEGRAM_CRYPT_SALT={salt_plain}\n",
        )

    lines: list[str] = []
    for section in parser.sections():
        lines.append(f"[{section}]")
        for key, val in parser[section].items():
            lines.append(f"{key} = {val}")
        lines.append("")
    _write_private_file(rclone_conf_path, "\n".join(lines))
    return rclone_conf_path


def _save_session(session_path: Path, teldrive_url: str, tokens: dict[str, Any]) -> None:
    payload = {
        "teldrive_url": teldrive_url.rstrip("/"),
        "refresh_token": str(tokens.get("refreshToken", "")),
        "updated_at": int(time.time()),
    }
    _write_private_file(session_path, json.dumps(payload, indent=2) + "\n")


def load_bearer_client(teldrive_url: str, session_path: Path) -> TelDriveClient:
    """Authenticate to TelDrive using stored refresh token and return Bearer client."""
    if not session_path.is_file():
        raise RuntimeError(
            f"TelDrive session file not found at {session_path}. Run 'faserf-backup telegram auth' first."
        )
    data = json.loads(session_path.read_text(encoding="utf-8"))
    refresh_token = str(data.get("refresh_token", "")).strip()
    if not refresh_token:
        raise RuntimeError(f"Empty refresh_token in {session_path}. Re-run 'faserf-backup telegram auth'.")
    anon = TelDriveClient(teldrive_url)
    tokens = anon.refresh_session(refresh_token)
    _save_session(session_path, teldrive_url, tokens)
    return TelDriveClient(teldrive_url, bearer_token=str(tokens["accessToken"]))


def cli_auth_teldrive(
    *,
    teldrive_url: str,
    rclone_conf_path: Path,
    session_path: Path,
    rclone_binary: str = "rclone-teldrive",
    api_key_name: str = "rclone-cli",
    channel_name: str = "cloud-storage",
    phone_mode: bool = False,
) -> dict[str, str]:
    """Authenticate to TelDrive v2 via terminal QR (or phone+OTP) and configure rclone."""
    anon = TelDriveClient(teldrive_url)
    health = anon.health_ready()
    print(f"TelDrive ready: status={health.get('status')} version={health.get('version')}")

    tokens: dict[str, Any]
    if phone_mode:
        phone = input("Telegram phone (E.164, e.g. +491701234567): ").strip()
        start = anon.phone_start(phone)
        flow_id = str(start["flowId"])
        code = input("Enter Telegram login code: ").strip()
        status, resp = anon.verify_code(flow_id, code)
        if status == 202 and resp.get("passwordRequired"):
            pw = getpass.getpass("Telegram 2FA password: ")
            tokens = anon.verify_password(flow_id, pw)
        elif status == 200 and "accessToken" in resp:
            tokens = resp
        else:
            raise RuntimeError(f"Unexpected verify-code response (HTTP {status}): {resp}")
    else:
        qr_resp = anon.qr_start()
        flow_id = str(qr_resp["flowId"])
        last_url = str(qr_resp.get("qrUrl", ""))
        if last_url:
            print("\nScan this QR code in Telegram -> Settings -> Devices -> Link Desktop Device:\n")
            _print_ascii_qr(last_url)
        tokens = {}
        deadline = time.time() + 300
        while time.time() < deadline:
            time.sleep(2)
            try:
                status, resp = anon.qr_poll(flow_id)
            except TelDriveApiError as exc:
                if exc.status in (400, 408, 410):
                    raise RuntimeError(f"QR login expired/failed: {exc.message}") from exc
                raise
            if status == 200 and "accessToken" in resp:
                tokens = resp
                break
            state = str(resp.get("state", "pending"))
            new_url = str(resp.get("qrUrl", ""))
            if new_url and new_url != last_url:
                last_url = new_url
                print("\nQR code refreshed — scan the updated code:\n")
                _print_ascii_qr(last_url)
            if state == "password_required":
                pw = getpass.getpass("Telegram 2FA password: ")
                tokens = anon.verify_password(flow_id, pw)
                break
        if not tokens:
            raise TimeoutError("Timed out waiting for Telegram QR login.")

    _save_session(session_path, teldrive_url, tokens)
    authed = TelDriveClient(teldrive_url, bearer_token=str(tokens["accessToken"]))

    channels = authed.list_channels()
    if not channels:
        ch = authed.create_channel(channel_name, selected=True)
        selected_channel = f"{ch.get('id')} ({ch.get('name')})"
    else:
        chosen = next((c for c in channels if c.get("selected")), channels[0])
        if not chosen.get("selected"):
            authed.select_channel(int(chosen["id"]))
        selected_channel = f"{chosen.get('id')} ({chosen.get('name')})"

    api_key_obj = authed.create_api_key(f"{api_key_name}-{int(time.time())}")
    api_key_secret = str(api_key_obj["secret"])
    write_rclone_teldrive_config(
        rclone_conf_path,
        teldrive_url=teldrive_url,
        api_key=api_key_secret,
        rclone_binary=rclone_binary,
    )
    print(f"Configured {rclone_conf_path} (chmod 600), channel={selected_channel}")
    return {"channel": selected_channel, "rclone_conf": str(rclone_conf_path), "session_path": str(session_path)}


async def _create_bots_via_botfather(
    *,
    api_id: int,
    api_hash: str,
    count: int,
    prefix: str,
    delay_s: float = 3.5,
) -> list[tuple[str, str]]:
    from telethon import TelegramClient  # type: ignore[import-untyped]
    from telethon.errors import SessionPasswordNeededError  # type: ignore[import-untyped]

    tmp_dir = Path(tempfile.mkdtemp(prefix="faserf-tg-bots-"))
    session_file = tmp_dir / "bootstrap"
    created: list[tuple[str, str]] = []
    client = TelegramClient(str(session_file), api_id, api_hash)
    try:
        await client.connect()
        if not await client.is_user_authorized():
            qr_login = await client.qr_login()
            print("\nScan this QR code in Telegram to create @BotFather helper bots (ephemeral session):\n")
            _print_ascii_qr(qr_login.url)
            try:
                await qr_login.wait(timeout=180)
            except SessionPasswordNeededError:
                pw = getpass.getpass("Telegram 2FA password: ")
                await client.sign_in(password=pw)

        botfather = await client.get_entity("BotFather")
        run_tag = secrets.token_hex(2)
        for idx in range(1, count + 1):
            display_name = f"{prefix} Worker {idx}"
            username = f"{prefix}_{run_tag}_{idx}_bot"
            async with client.conversation(botfather, timeout=30) as conv:
                await conv.send_message("/newbot")
                resp1 = await conv.get_response()
                if "already have" in resp1.raw_text.lower() or "20 bots" in resp1.raw_text.lower():
                    print(f"Stopping early: BotFather limit reached ({resp1.raw_text.strip()[:120]})")
                    break
                await conv.send_message(display_name)
                await conv.get_response()
                await conv.send_message(username)
                resp3 = await conv.get_response()
                match = _BOT_TOKEN_RE.search(resp3.raw_text)
                if match:
                    created.append((username, match.group(1)))
                    print(f"  Created @{username}")
                else:
                    print(f"  WARNING: Unexpected BotFather response for @{username}: {resp3.raw_text[:160]}")
            if idx < count:
                await asyncio.sleep(delay_s)
        return created
    finally:
        try:
            await client.disconnect()
        except OSError as exc:
            print(f"  NOTE: Telegram disconnect cleanup warning: {exc}")
        shutil.rmtree(tmp_dir, ignore_errors=True)


def bootstrap_bots(
    *,
    teldrive_url: str,
    session_path: Path,
    count: int = 5,
    prefix: str = "faserf_td",
    api_id: int = 2496,
    api_hash: str = "8da85b0d5bfe62527e5b244c209159c3",
) -> dict[str, Any]:
    """Create helper bots via @BotFather, register & provision them in TelDrive."""
    if count < 1 or count > 20:
        raise ValueError("Bot count must be between 1 and 20")
    authed = load_bearer_client(teldrive_url, session_path)
    bots = asyncio.run(
        _create_bots_via_botfather(
            api_id=api_id,
            api_hash=api_hash,
            count=count,
            prefix=prefix,
        )
    )
    if not bots:
        raise RuntimeError("No bots were created via @BotFather.")

    tokens = [tok for _, tok in bots]
    usernames = [name for name, _ in bots]
    add_resp = authed.add_bots(tokens)
    prov_resp = authed.provision_bots()
    print("\nRegistered bots in TelDrive. To bypass Telegram's 24h admin-promotion lock,")
    print("add these bots as admins in your private storage channel from your phone:")
    for name in usernames:
        print(f"  - @{name}")
    return {
        "created_usernames": usernames,
        "failed_indexes": add_resp.get("failedIndexes", []),
        "provision_job_ids": prov_resp.get("jobIds", []),
    }
