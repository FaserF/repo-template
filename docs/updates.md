# FaserF Unified Update Platform Guide

Every FaserF repository shares one GitHub Releases update specification ([`shared/ecosystem/update-check-spec.md`](../shared/ecosystem/update-check-spec.md)) and conformance suite ([`shared/ecosystem/update-conformance/`](../shared/ecosystem/update-conformance/)).

## Packages & Modules

| Ecosystem | Package / Path | Install / Sync |
|---|---|---|
| Python core & desktop | `packages/faserf-update-core` (`faserf_update_core`) | PyPI + vendored into HA integrations |
| Home Assistant integrations | `packages/faserf-ha-templates` (`update_base.py`) | Vendored via `scripts/ha_update_sync.py` into `custom_components/<domain>/` |
| Home Assistant add-ons (Python) | `packages/faserf-addon-sdk` (`update_routes.py`, `release_cache.py`) | PyPI |
| Home Assistant add-ons (Bash) | `shared/update/bash/faserf_integration_install.sh` | Synced to `hassio-addons/.scripts/shared/10-integration-install.sh` |
| Web / TypeScript UIs | `frontend-template/update-client` (`@faserf/update-client`) + `@faserf/addon-ui` + `@faserf/ha-ui` | GitHub Packages npm |
| Android / Kotlin | `android-packages/updater-core`, `updater-ui`, `updater-shizuku`, `updater-root` | GitHub Packages Maven (`de.faserf`) |
| Go services | `go/updatecheck` | Go module `github.com/FaserF/repo-template/go/updatecheck` |
| Jellyfin plugins (C#) | `packages/FaserF.Jellyfin.Common/Updates/` | GitHub Packages NuGet |

## Guarantees

- **No client tokens:** ETag/304 + persisted JSON cache + 24 h TTL (±10 % jitter) + 15 min manual cooldown + `Retry-After`/`X-RateLimit-Reset` backoff + `releases.atom` & raw `CHANGELOG.md` fallbacks.
- **No downgrades:** Lenient SemVer 2.0 + CalVer + prerelease (`dev < alpha < beta < rc < stable < post`). Mutable tags (`latest`, `main`, `nightly`, etc.) are ignored.
- **Integrity:** Downloads refuse missing SHA-256 (checks asset `digest` first, then `SHA256SUMS.txt` basename match).
- **Safe installs:** Atomic swaps with rollback copy (HA integrations & bash installer), tiered silent → prompt → optional Shizuku/root → `ACTION_VIEW` (Android).
- **Safe changelogs:** Multi-release aggregation, GFM rendering with HTML escaping + DOMPurify (TS) and Compose M3 markdown (Android).
