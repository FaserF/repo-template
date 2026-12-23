# FaserF Unified Update Check Specification

Version: `2.0.0`  
Applies to: Python (`faserf_update_core`), TypeScript (`@faserf/update-client`), Kotlin (`de.faserf:updater-core`), Go (`github.com/FaserF/repo-template/go/updatecheck`), C# (`FaserF.Jellyfin.Common.Updates`), and Bash (`faserf_integration_install.sh`).

## 1. Source of Truth & Authentication

- **Primary source:** GitHub Releases API `GET https://api.github.com/repos/{owner}/{repo}/releases?per_page=30` (or `/releases/latest` only when the repo is known to have zero prereleases and channel is `stable` — prefer the list endpoint for single-request channel parity and changelog aggregation).
- **No client tokens:** Clients never embed or require GitHub tokens. Reliability relies on ETag/304, persisted caching, rate-limit backoff, and non-API fallbacks.
- **Required request headers:**
  - `Accept: application/vnd.github+json`
  - `X-GitHub-Api-Version: 2022-11-28`
  - `User-Agent: faserf-update/<libver> (<app>/<ver>)`
  - `If-None-Match: <etag>` (when cached)
- **Timeout & retry:** 10 s per request; at most 1 retry with random jitter (0.5–2.0 s) on transient network/5xx errors.
- **Single-flight:** At most one in-flight check per `(repo, channel)`. Concurrent callers await the same result.

## 2. Cadence, Throttling & Rate-Limit Backoff

| Rule | Value |
|---|---|
| Default check interval / cache TTL | `86400 s` (24 h) ±10 % jitter |
| Manual `force=True` minimum cooldown | `900 s` (15 min); still sends `If-None-Match` |
| HTTP `403` (`X-RateLimit-Remaining: 0`) or `429` | `next_allowed_at = reset_ts` (from `X-RateLimit-Reset` or `Retry-After`), clamped to `[60 s, 86400 s]` |
| HTTP `5xx` / timeout / DNS error | Exponential backoff: `300 s × 2^step`, clamped to `[300 s, 21600 s]` (5 min – 6 h) |
| HTTP `304 Not Modified` | Keep cached `releases` and `etag`; update `fetched_at` and reset `backoff_step = 0` |
| Failure handling | **Never** overwrite last known good `releases` or `etag` on non-200/304 responses |

## 3. Fallback Chain

When the REST API fails (403/429 rate-limited, 5xx, timeout, DNS):

1. **Atom feed:** `GET https://github.com/{owner}/{repo}/releases.atom` — parse `<entry>` tags (`id`/`link` → tag, `<title>`, `<updated>`, `<content>`). Drafts are absent from Atom. Prerelease status is inferred from the tag suffix (`-alpha`/`-beta`/`-rc`/`-dev`).
2. **Raw changelog:** `GET https://raw.githubusercontent.com/{owner}/{repo}/{default_branch}/CHANGELOG.md` — parse `## [x.y.z]` / `## x.y.z` headings to supplement missing release notes or discover the newest version if Atom also fails.
3. **Stale persisted cache:** Return previously cached `releases` marked `stale = true` and `source = "cache"`.

Note: `source` is one of `"api" | "atom" | "raw" | "cache"`.

## 4. Persisted Cache Schema (`update-cache.json`)

Written atomically (temp file in same directory + rename/replace):

```json
{
  "schema_version": 2,
  "repos": {
    "owner/repo": {
      "etag": "\"abc123\"",
      "fetched_at": 1766469600,
      "next_allowed_at": 1766556000,
      "backoff_step": 0,
      "source": "api",
      "last_error": null,
      "releases": [
        {
          "tag_name": "v1.2.3",
          "name": "v1.2.3",
          "prerelease": false,
          "draft": false,
          "published_at": "2026-12-20T12:00:00Z",
          "html_url": "https://github.com/owner/repo/releases/tag/v1.2.3",
          "body": "### Changes\n- ...",
          "assets": [
            {
              "name": "app-1.2.3.apk",
              "size": 12345678,
              "digest": "sha256:0123...",
              "browser_download_url": "https://github.com/owner/repo/releases/download/v1.2.3/app-1.2.3.apk"
            }
          ]
        }
      ]
    }
  }
}
```

## 5. Version Precedence Rules

Lenient SemVer 2.0 + CalVer rules (enforced by `update-conformance/version_compare.json`):

1. Strip bracketed metadata `(…)` / `[…]`, whitespace, and variant suffixes (`-alpine`, `-slim`, `-bookworm`, `-bullseye`, `-jammy`, `-noble`).
2. Strip a leading `v`/`V`, or a `<name>-` prefix before the first digit segment (e.g. `shielddns-v1.2.3` → `1.2.3`, `my-app-2.0.0-beta.1` → `2.0.0-beta.1`).
3. Ignore `+build` metadata for precedence (e.g. `1.2.3+build.42` == `1.2.3`).
4. Mutable tags (`latest`, `main`, `master`, `edge`, `nightly`, `snapshot`, `canary`, `dev`) are **never** parsed as versions and **never** offered as updates.
5. `dev-<sha>` (e.g. `dev-abc1234`) cannot be numerically ordered; compare by `published_at` timestamp (newer timestamp wins). If timestamps are absent or equal, treat equal.
6. Split core numeric tuple (e.g. `1.2` → `(1, 2, 0)` when comparing against `1.2.0`; trailing zeros equal for numeric core). CalVer `2026.12.1` compares as `(2026, 12, 1)`.
7. Prerelease precedence:
   - A release **without** prerelease beats one with the same core **with** prerelease (`1.2.0 > 1.2.0-rc.1`).
   - Split prerelease on `.`, `-`, `_`, and letter↔digit boundaries (`rc10` → `["rc", 10]`, `beta.2` → `["beta", 2]`, `b1` → `["b", 1]`).
   - Normalize stage aliases when first token is a known label: `dev` < `alpha`/`a` < `beta`/`b` < `rc` < `""` (stable) < `post`.
   - Unknown alphanumeric identifiers compare lexically (case-insensitive) after numeric identifiers (numeric < alphanumeric per SemVer 2.0).
   - Purely numeric identifiers compare numerically (`2 < 10`, `rc9 < rc10`).
   - If all leading identifiers match, shorter prerelease list has lower precedence (`1.0.0-beta < 1.0.0-beta.1`).

## 6. Channel & Candidate Selection

Channels: `stable` (default), `beta`, `dev`.

1. Exclude any release with `draft == true`.
2. Exclude mutable tags (`latest`, `main`, `master`, `edge`, `nightly`, `snapshot`, `canary`, `dev`).
3. Classify each release:
   - `dev`: tag matches `(^|[-.])dev([-.]|\d|$)` (including `dev-<sha>`).
   - `beta`: `prerelease == true` (and not `dev`) OR tag matches `-(alpha|a|beta|b|rc)([-.]?\d+)?`.
   - `stable`: neither `dev` nor `beta` (and `prerelease == false`).
4. Channel eligibility:
   - `stable` → `{stable}`
   - `beta` → `{stable, beta}` (beta users are also offered newer stable releases)
   - `dev` → `{stable, beta, dev}`
5. If asset selection is required (`require_asset == true`), exclude releases without a matching asset.
6. **No-downgrade clamp:** Exclude releases where `compare(candidate, installed) <= 0` (for `dev-<sha>`, compare `published_at`).
7. Pick the maximum eligible release by precedence (tie-break by `published_at`).
8. **Skip version:** If `skip_version` is set and equals the chosen target tag (normalized), return `UpToDate` with `skipped_version = target.tag_name`. A newer version than `skip_version` supersedes the skip.

## 7. Asset Selection & Integrity

1. Filter release assets by optional `exact_name` or `glob` patterns (case-insensitive), then optional `abi` (e.g. `arm64-v8a`, `armeabi-v7a`, `x86_64`), `flavor`, `os`, `arch`.
   - Prefer more specific matches (exact > ABI/flavor/arch match > universal/noarch > generic glob).
   - **Never** blindly pick an arbitrary first `*.apk` if a flavor/ABI filter failed to match.
2. Resolve expected SHA-256:
   - First: asset `digest` field matching `sha256:<64 hex>`.
   - Second: `SHA256SUMS.txt` asset in the same release — parse lines `<hex>  <path>` and match by **basename** of `<path>` against the chosen asset name.
   - If neither provides a valid 64-char hex digest: **refuse install** (check-only result is still allowed with `sha256_verified = false`).

## 8. Changelog Aggregation

- `between[]` contains all eligible-channel releases with `installed < v <= target`, sorted **newest first**.
- Each entry: `{tag_name, name, published_at, html_url, body, prerelease}`.
- When using raw `CHANGELOG.md` fallback, extract matching `## [x.y.z]` / `## x.y.z` sections.
- UIs render GFM markdown safely (sanitized HTML in TS via `marked` + `DOMPurify`; native Compose renderer in Android; HA `release_notes()` markdown). Auto-link `#123` and `@user` to GitHub, lazy-load & size-cap images, open links externally (`target="_blank" rel="noopener"`).

## 9. Check Result & Install State Machine

Check result (sealed/discriminated):

- `available`: `{target, between[], asset?, sha256?, source, stale, checked_at, skipped_version?}`
- `up_to_date`: `{installed_version, source, stale, checked_at, skipped_version?}`
- `failed`: `{reason, retryable, next_allowed_at?, last_known?, checked_at}`

Install state machine:

```text
idle -> checking -> available -> downloading{pct,bytes,total,bps} -> verifying -> installing -> (restart_required | done)
                                                                                             -> failed{reason,retryable}
                                                                                             -> rolled_back
```

## 10. Optional REST / SSE Contract for UIs

- `GET  /api/update/status` → current state, check result, settings, `last_checked_at`, `next_allowed_at`, `source`, `stale`
- `POST /api/update/check` `{force?: bool}` → triggers check (respects 15 min manual cooldown)
- `POST /api/update/install` → starts install / Supervisor update (returns 409 if already running, 400 if notify-only)
- `POST /api/update/settings` `{channel?, auto_mode?, skip_version?}` → persists settings
- `GET  /api/update/events` → SSE stream of state transitions & download progress (fallback: 1 s polling on `/api/update/status`)
