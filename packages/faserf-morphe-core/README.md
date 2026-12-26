# faserf-morphe-core

Modular, de-personalized Python 3.14+ library extracted for automated Morphe and ReVanced APK pipelines.

## Modules

- `faserf_morphe.models` — shared dataclasses, enums, and security exceptions (`SecurityError`, `PublicRepoRefusedError`).
- `faserf_morphe.engine.patcher` — Morphe (`.mpp`) vs ReVanced (`.rvp`/`.jar`) auto-detection, safe argv builder, zero-patch guard, and version fallback runner.
- `faserf_morphe.engine.update_checker` — incremental rebuild planner comparing patch signatures and store versions against `manifest.json`.
- `faserf_morphe.engine.signer` — `zipalign` + `apksigner` command builder/runner with `0600` temp keystore cleanup and optional `apktool` resource-fix fallback.
- `faserf_morphe.publishers.storage` — pluggable private publishers (`LocalVolumePublisher`, `CloudflareR2Publisher`, `PrivateGitHubReleasePublisher`) with strict repo-visibility enforcement.
- `faserf_morphe.publishers.fdroid` — AutoMorph `catalog.json` and F-Droid `index-v2.json` generators.
- `faserf_morphe.deploy.adb_deployer` — generic MCPHub/ADB and MQTT webhook fleet deployment triggers.

## Security Guardrail

`PrivateGitHubReleasePublisher` always queries `GET /repos/{owner}/{repo}` and requires `"private": true` before creating a release or uploading any asset. Public repos, unverified visibility, API errors, and explicitly denylisted repos raise `PublicRepoRefusedError`.

## Environment Variables

- `MORPHE_STORAGE_MODE`: `local` | `r2` | `private_github`
- `MORPHE_LOCAL_DIR`: target directory for `local` mode
- `MORPHE_BASE_URL`: optional download base URL for `local` mode
- `MORPHE_RELEASE_REPO`: `owner/repo` target for `private_github` mode (must be private)
- `MORPHE_GITHUB_TOKEN` (fallback `GITHUB_TOKEN`): API token for `private_github` mode
- `MORPHE_FORBIDDEN_REPOS`: optional comma-separated additional `owner/repo` denylist
- `MORPHE_R2_ENDPOINT`, `MORPHE_R2_BUCKET`, `MORPHE_R2_ACCESS_KEY`, `MORPHE_R2_SECRET_KEY`: credentials for `r2` mode

## Tests

```bash
uv run --no-project --python 3.14 --with pytest --with requests pytest tests/ -q
```
