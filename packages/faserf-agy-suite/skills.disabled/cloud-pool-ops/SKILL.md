---
name: cloud-pool-ops
description: Manage the multi-cloud unified encrypted storage pool (10 TB Google Drive via Rclone Crypt + Chunker + Union), store persistent files, and execute emergency host disk evacuation when any node drops below 50 GB free space.
---

# Unified Cloud Storage Pool & Emergency Host Evacuation

The environment features an aggregated 10 TB encrypted virtual cloud storage pool (`cloud_pool_crypt:`) combining multiple 5 TB Google Drive accounts with AES-256 client-side zero-knowledge encryption and 256 MB chunking.

## 1. Storage Topography & Mounts

- **Decrypted FUSE Mount:** `<cloud-pool-mount>/`
- **Rclone Remote:** `cloud_pool_crypt:`
- **Management Web UI:** `https://storage.example.com` (AList + Rclone Web GUI over private VPN)
- **Directory Layout:**
  - `<cloud-pool-mount>/tv/`: Streaming TV series & anime (linked into Jellyfin)
  - `<cloud-pool-mount>/movies/`: Streaming movies
  - `<cloud-pool-mount>/ha/`: Home Assistant media archives
  - `<cloud-pool-mount>/archives/`: Large persistent exports, audio archives, OCR PDFs, telemetry dumps
  - `<cloud-pool-mount>/backups/`: System backups and emergency offload targets
    - `<primary-host>/`: Primary cloud VM backups
    - `<worker-host>/`: Secondary worker backups
    - `<ha-host>/`: Home Assistant OS backups

## 2. Agent Storage Policy

- **Large & Long-Term Files:** Store heavy assets, database dumps, and historical archives in `<cloud-pool-mount>/archives/`.
- **Zero-Knowledge Privacy:** All data passing through `cloud_pool_crypt:` is encrypted with AES-256 before leaving the VM. Raw Google Drive accounts only store obfuscated chunks inside `encrypted_chunks/`. Existing personal Google Drive data remains 100% isolated and untouched.

## 3. Host / Worker Low Disk Emergency Evacuation

When any node runs critically low on disk space:

- **Alert Condition:** Free space $< 50\text{ GB}$ OR root partition usage $> 85\%$ on `<primary-host>`, `<worker-host>`, or `<ha-host>`.
- **Autonomous Emergency Procedure:**
  1. Identify heavy consumers:
     `df -h /` and `du -ahx <docker-data-dir> | sort -rh | head -n 20`
  2. Safely compress and move historical logs, old database snapshots, completed download staging, or build artifacts:
     `rclone move <local_path> cloud_pool_crypt:backups/<node>/ --transfers=4 -v`
     (or `mv <local_path> <cloud-pool-mount>/backups/<node>/`)
  3. Clean dangling docker builder cache where applicable (`docker builder prune -f` via Komodo API).
  4. Never delete active application state or running databases.

## 4. Quota Balancing & Expiration Engine

- **Headroom Monitoring:** Always maintain $\ge 50\text{ GB}$ free safety margin per Google account.
- **Check Status:**
  `python3 <balancer-script> --status`
- **Autonomous Evacuation on Subscription Expiry:**
  If an account expires or approaches depletion:
  `python3 <balancer-script> --evacuate <remote_raw>`

## 5. Encryption Keys & Disaster Recovery Backup

- **Master Encryption Keys:** `<rclone-key-path>` and `<rclone-config-path>`.
- **Object Storage Auto-Backup:** Daily at 04:00 via `<maintenance-script>` and Komodo Action `Daily Host Maintenance`.
- **Sync Policy:** Synchronizes keys to object storage (`keys/gdrive_encryption_keys.tar.gz` + `keys/gdrive_encryption_keys.sha256`) and local persistent replica whenever missing or outdated. Also bundles keys and rclone topology into the daily Golden Disaster Recovery archive.
- **Verification Commands:**
  - `python3 <balancer-script> --verify-keys`
  - `python3 <balancer-script> --status`
  - `python3 <maintenance-script> --keys-only`
- **Disaster Recovery on Foreign Host:**
  1. Download `gdrive_encryption_keys.tar.gz` from object storage bucket `<backup-bucket>` (`keys/` folder).
  2. Extract `rclone.conf` and the master encryption key into `~/.config/rclone/` (`chmod 600 ~/.config/rclone/*`).
  3. Run `rclone mount cloud_pool_crypt: <mountpoint> --allow-other` to decrypt all 10 TB Google Drive data immediately on any Linux/Mac/Windows system.
