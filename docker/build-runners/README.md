# FaserF Reusable Build Runners & FIFO Queue

Centralized, cache-sharing Docker builders for Android/Gradle (`faserf/builder-android:latest`) and
Jellyfin Plugin/.NET 10 (`faserf/builder-jellyfin:latest`), orchestrated by an authenticated HTTP FIFO
queue daemon (`build-queue`).

## Concurrency & Caching

- **Per-type concurrency = 1** (up to 1 Android + 1 Jellyfin build in parallel, strict FIFO per type).
- Default resource caps: Android `2.5` CPU / `4g` RAM, Jellyfin `2.0` CPU / `2g` RAM.
- Shared host caches:
  - Android: `android-sdk` (`/opt/android-sdk`), `gradle-cache` (`/opt/gradle-cache`)
  - Jellyfin: `nuget-cache` (`/opt/nuget-cache`)
- Job logs and collected artifacts (`.apk`, `.aab`, Release `.dll`, `.zip`) are retained for 24h (`ARTIFACT_TTL_HOURS`).

## API Endpoints

| Method | Path | Auth | Description |
| --- | --- | --- | --- |
| `GET` | `/health` | No | Queue status, active/queued counts, free disk MB |
| `GET` | `/v1/jobs` | Bearer | List recent jobs |
| `POST` | `/v1/jobs` | Bearer | Submit `{runner_type, command, workspace_path \| git_url, git_ref?, patch?, env?, timeout_s?}` |
| `GET` | `/v1/jobs/<id>` | Bearer | Job status, queue position, artifacts, last 80 log lines |
| `GET` | `/v1/jobs/<id>/logs` | Bearer | Full UTF-8 build log |
| `GET` | `/v1/jobs/<id>/artifacts/<file>` | Bearer | Download collected build artifact |
| `POST` | `/v1/jobs/<id>/cancel` | Bearer | Cancel queued or running job |

## Setup

```bash
cp .env.example .env # or create .env with BUILD_QUEUE_TOKEN=<random>
docker compose --profile builders build
docker compose up -d build-queue
```

## Agent Usage (`faserf-agy-suite`)

```bash
python3 scripts/suite_cli.py build run --type android --cwd . --cmd "./gradlew testDebugUnitTest"
python3 scripts/suite_cli.py build run --type jellyfin --cwd . --cmd "dotnet build -c Release"
```

Set `LOCAL_BUILD_OK=1` to bypass the `PreToolUse` hard block when debugging locally.
