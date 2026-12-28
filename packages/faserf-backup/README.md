# `faserf-backup`

Centralized dual-replica backup orchestration, strict `keep_secondary` (default `1`) retention, metadata DR-guard archiving, and CLI-only TelDrive v2 authentication/bot-bootstrapping utilities.

## Features

- **Declarative TOML manifests** with `${ENV_VAR}` expansion (`validate`, `status`, `mirror`).
- **Multi-binary rclone support** (e.g. stock `rclone` for Google Drive primary, `rclone-teldrive` for Telegram secondary).
- **Upload-before-prune invariant**: verifies remote size/existence on secondary before deleting older copies, guaranteeing a failed upload never destroys the prior backup.
- **Artifact modes**: `file_pattern` (with paired sidecars like `.metadata.json`), `dated_dir`, and `snapshot_dir`.
- **DR guard (`dr-backup`)**: dumps metadata PostgreSQL DB (`set -o pipefail`), bundles encryption keys/configs with `SHA256SUMS.txt`, replicates to primary cloud storage and optional Cloudflare R2.
- **CLI-only TelDrive v2 helpers (`telegram auth`, `telegram bootstrap-bots`, `telegram bots-status`)**: QR/OTP login, API key creation, zero-knowledge `crypt` config writer, and ephemeral `@BotFather` bot provisioning.

## Install

```bash
pip install -e ./packages/faserf-backup
# With optional TelDrive QR/BotFather dependencies:
pip install -e './packages/faserf-backup[telegram]'
```

## Quick Start

```bash
faserf-backup validate --config examples/fleet-backup.example.toml
faserf-backup mirror --config /etc/faserf-backup/fleet.toml --dry-run
faserf-backup status --config /etc/faserf-backup/fleet.toml
```
