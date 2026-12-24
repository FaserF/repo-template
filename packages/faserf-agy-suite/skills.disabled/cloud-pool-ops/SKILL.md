---
name: cloud-pool-ops
description: Manage the multi-cloud unified encrypted storage pool (10 TB Google Drive via Rclone Crypt + Chunker + Union), store persistent files, and execute emergency host disk evacuation when any node drops below 50 GB free space.
---

# Unified Cloud Storage Pool & Emergency Host Evacuation

The environment features an aggregated 10 TB encrypted virtual cloud storage pool (`cloud_pool_crypt:`) combining multiple 5 TB Google Drive accounts with AES-256 client-side zero-knowledge encryption and 256 MB chunking.

## 1. Storage Topography & Mounts

- **Decrypted FUSE Mount:** `/opt/docker/data/media/cloud_pool/`
- **Rclone Remote:** `cloud_pool_crypt:`
- **Management Web UI:** `https://storage.example.com` (AList + Rclone Web GUI over private VPN)
- **Directory Layout:**
  - `/opt/docker/data/media/cloud_pool/tv/`: Streaming TV series & anime (linked into Jellyfin)
  - `/opt/docker/data/media/cloud_pool/movies/`: Streaming movies
  - `/opt/docker/data/media/cloud_pool/ha/`: Home Assistant media archives
  - `/opt/docker/data/media/cloud_pool/hermes/`: Large persistent exports, audio archives, OCR PDFs, telemetry dumps
  - `/opt/docker/data/media/cloud_pool/backups/`: System backups and emergency offload targets
    - `oracle-vm/`: Oracle Cloud VM backups
    - `dell-worker/`: Dell Precision worker backups
    - `homeassistant/`: HA OS backups

## 2. Hermes Storage Policy

- **Large & Long-Term Files:** Store heavy assets, database dumps, and historical archives in `/opt/docker/data/media/cloud_pool/hermes/`.
- **Zero-Knowledge Privacy:** All data passing through `cloud_pool_crypt:` is encrypted with AES-256 before leaving the VM. Raw Google Drive accounts only store obfuscated chunks inside `encrypted_chunks/`. Existing personal Google Drive data remains 100% isolated and untouched.

## 3. Host / Worker Low Disk Emergency Evacuation

When any node runs critically low on disk space:

- **Alert Condition:** Free space $< 50\text{ GB}$ OR root partition usage $> 85\%$ on `oracle-vm`, `dell-worker`, or `homeassistant`.
- **Autonomous Emergency Procedure:**
  1. Identify heavy consumers:
     `df -h /` and `du -ahx /opt/docker/data | sort -rh | head -n 20`
  2. Safely compress and move historical logs, old database snapshots, completed download staging, or build artifacts:
     `rclone move <local_path> cloud_pool_crypt:backups/<node>/ --transfers=4 -v`
     (or `mv <local_path> /opt/docker/data/media/cloud_pool/backups/<node>/`)
  3. Clean dangling docker builder cache where applicable (`docker builder prune -f` via Komodo API).
  4. Never delete active application state or running databases.

## 4. Quota Balancing & Expiration Engine

- **Headroom Monitoring:** Always maintain $\ge 50\text{ GB}$ free safety margin per Google account.
- **Check Status:**
  `python3 /usr/local/bin/cloud-storage-balancer.py --status`
- **Autonomous Evacuation on Subscription Expiry:**
  If an account expires or approaches depletion:
  `python3 /usr/local/bin/cloud-storage-balancer.py --evacuate <remote_raw>`

## 5. Encryption Keys & Disaster Recovery Backup

- **Master Encryption Keys:** `/home/ubuntu/.config/rclone/master_encryption_key.txt` and `rclone.conf`.
- **Cloudflare Storage Auto-Backup:** Daily at 04:00 via `/usr/local/bin/jarvis-maintenance.py` and Komodo Action `Daily Host Maintenance`.
- **Sync Policy:** Synchronizes keys to Cloudflare R2 (`keys/gdrive_encryption_keys.tar.gz` + `keys/gdrive_encryption_keys.sha256`) and local persistent replica whenever missing or outdated ("wenn veraltet oder noch nicht gesichert"). Also bundles keys and rclone topology into the daily Golden Disaster Recovery archive.
- **Verification Commands:**
  - `python3 /usr/local/bin/cloud-storage-balancer.py --verify-keys`
  - `python3 /usr/local/bin/cloud-storage-balancer.py --status`
  - `python3 /usr/local/bin/jarvis-maintenance.py --keys-only`
- **Disaster Recovery on Foreign Host:**
  1. Download `gdrive_encryption_keys.tar.gz` from Cloudflare R2 bucket `jarvis-backups` (`keys/` folder).
  2. Extract `rclone.conf` and `master_encryption_key.txt` into `~/.config/rclone/` (`chmod 600 ~/.config/rclone/*`).
  3. Run `rclone mount cloud_pool_crypt: <mountpoint> --allow-other` to decrypt all 10 TB Google Drive data immediately on any Linux/Mac/Windows system.
