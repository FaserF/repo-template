"""Command-line interface for faserf-backup."""

from __future__ import annotations

import argparse
import json
import os
import sys
from collections.abc import Sequence
from pathlib import Path

from faserf_backup.config import load_manifest
from faserf_backup.dr_guard import run_dr_backup
from faserf_backup.mirror import MirrorEngine
from faserf_backup.notify import send_alert
from faserf_backup.rclone_runner import RcloneRunner
from faserf_backup.telegram_bots import (
    bootstrap_bots,
    cli_auth_teldrive,
    load_bearer_client,
)


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="faserf-backup", description="Dual-replica backup mirror & TelDrive CLI")
    sub = parser.add_subparsers(dest="command", required=True)

    p_val = sub.add_parser("validate", help="Validate TOML backup manifest")
    p_val.add_argument("--config", required=True, type=Path)

    p_status = sub.add_parser("status", help="Compare primary and secondary backup states")
    p_status.add_argument("--config", required=True, type=Path)
    p_status.add_argument("--json", action="store_true")

    p_mirror = sub.add_parser("mirror", help="Mirror newest backup per product to secondary (keep max N)")
    p_mirror.add_argument("--config", required=True, type=Path)
    p_mirror.add_argument("--product", action="append", default=[])
    p_mirror.add_argument("--dry-run", action="store_true")
    p_mirror.add_argument("--force", action="store_true")
    p_mirror.add_argument("--json", action="store_true")

    p_dr = sub.add_parser("dr-backup", help="Create and replicate DR bundle (DB + encryption keys)")
    p_dr.add_argument("--config", required=True, type=Path)
    p_dr.add_argument("--dry-run", action="store_true")

    p_tg = sub.add_parser("telegram", help="CLI-only TelDrive authentication and bot helpers")
    tg_sub = p_tg.add_subparsers(dest="tg_command", required=True)

    p_auth = tg_sub.add_parser("auth", help="Authenticate to TelDrive v2 via terminal QR and write rclone config")
    p_auth.add_argument("--teldrive-url", default="http://127.0.0.1:8094")
    p_auth.add_argument("--rclone-conf", required=True, type=Path)
    p_auth.add_argument("--session-file", type=Path, default=None)
    p_auth.add_argument("--rclone-binary", default="rclone-teldrive")
    p_auth.add_argument("--channel-name", default="cloud-storage")
    p_auth.add_argument("--phone", action="store_true", help="Use phone + OTP login instead of QR")

    p_bots = tg_sub.add_parser("bootstrap-bots", help="Create helper bots via @BotFather and register in TelDrive")
    p_bots.add_argument("--teldrive-url", default="http://127.0.0.1:8094")
    p_bots.add_argument("--rclone-conf", required=True, type=Path)
    p_bots.add_argument("--session-file", type=Path, default=None)
    p_bots.add_argument("--count", type=int, default=5)
    p_bots.add_argument("--prefix", default="faserf_td")
    p_bots.add_argument("--api-id", type=int, default=int(os.environ.get("TELEGRAM_API_ID", "2496")))
    p_bots.add_argument(
        "--api-hash",
        default=os.environ.get("TELEGRAM_API_HASH", "8da85b0d5bfe62527e5b244c209159c3"),
    )

    p_bots_st = tg_sub.add_parser("bots-status", help="List registered bots in TelDrive")
    p_bots_st.add_argument("--teldrive-url", default="http://127.0.0.1:8094")
    p_bots_st.add_argument("--rclone-conf", required=True, type=Path)
    p_bots_st.add_argument("--session-file", type=Path, default=None)

    return parser


def _default_session_path(rclone_conf: Path, explicit: Path | None) -> Path:
    if explicit is not None:
        return explicit
    return rclone_conf.with_name("teldrive-session.json")


def main(argv: Sequence[str] | None = None) -> int:
    parser = _build_parser()
    args = parser.parse_args(argv)

    if args.command == "validate":
        manifest = load_manifest(args.config)
        enabled = sum(1 for p in manifest.products if p.enabled)
        print(
            f"OK: {len(manifest.products)} products ({enabled} enabled) | "
            f"primary={manifest.primary.remote_prefix} | secondary={manifest.secondary.remote_prefix}"
        )
        return 0

    if args.command == "status":
        manifest = load_manifest(args.config)
        engine = MirrorEngine(manifest, RcloneRunner(manifest.primary), RcloneRunner(manifest.secondary))
        statuses = engine.status()
        if args.json:
            print(
                json.dumps(
                    [
                        {
                            "name": s.name,
                            "mode": s.mode,
                            "primary_latest": s.primary_latest,
                            "secondary_count": s.secondary_count,
                            "secondary_items": list(s.secondary_items),
                            "synced": s.synced,
                        }
                        for s in statuses
                    ],
                    indent=2,
                )
            )
            return 0
        for s in statuses:
            mark = "OK" if s.synced else "PENDING"
            print(f"[{mark}] {s.name} ({s.mode}): primary={s.primary_latest or '-'} secondary_count={s.secondary_count}")
        return 0

    if args.command == "mirror":
        manifest = load_manifest(args.config)
        engine = MirrorEngine(manifest, RcloneRunner(manifest.primary), RcloneRunner(manifest.secondary))
        selected = set(args.product) if args.product else None
        results = engine.mirror(products=selected, dry_run=args.dry_run, force=args.force)
        errors = [r for r in results if r.status == "error"]
        if args.json:
            print(json.dumps([r.to_dict() for r in results], indent=2))
        else:
            for r in results:
                extra = f" ({r.detail})" if r.detail else ""
                print(
                    f"[{r.status}] {r.name}: artifact={r.artifact or '-'} "
                    f"bytes={r.bytes_transferred} pruned={r.pruned_count}{extra}"
                )
        if errors:
            summary = "; ".join(f"{e.name}: {e.detail}" for e in errors)
            send_alert(manifest.notify, "faserf-backup mirror failed", summary, level="error")
            return 1
        return 0

    if args.command == "dr-backup":
        manifest = load_manifest(args.config)
        res = run_dr_backup(manifest, RcloneRunner(manifest.primary), dry_run=args.dry_run)
        print(
            f"[{res.status}] archive={res.archive_name or '-'} bytes={res.size_bytes} "
            f"primary={res.primary_uploaded} r2={res.r2_uploaded} pruned={res.pruned_count}"
            + (f" ({res.detail})" if res.detail else "")
        )
        return 0 if res.status in {"ok", "would_backup", "disabled"} else 1

    if args.command == "telegram":
        session_path = _default_session_path(args.rclone_conf, args.session_file)
        if args.tg_command == "auth":
            cli_auth_teldrive(
                teldrive_url=args.teldrive_url,
                rclone_conf_path=args.rclone_conf,
                session_path=session_path,
                rclone_binary=args.rclone_binary,
                channel_name=args.channel_name,
                phone_mode=args.phone,
            )
            return 0
        if args.tg_command == "bootstrap-bots":
            res_bots = bootstrap_bots(
                teldrive_url=args.teldrive_url,
                session_path=session_path,
                count=args.count,
                prefix=args.prefix,
                api_id=args.api_id,
                api_hash=args.api_hash,
            )
            print(json.dumps(res_bots, indent=2))
            return 0
        if args.tg_command == "bots-status":
            client = load_bearer_client(args.teldrive_url, session_path)
            bots = client.list_bots()
            print(json.dumps(bots, indent=2))
            return 0

    parser.print_help()
    return 2


if __name__ == "__main__":
    sys.exit(main())
