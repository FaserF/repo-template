# Modular Reusable CI/CD Workflows

All repositories invoke thin caller workflows pointing to `FaserF/repo-template/.github/workflows/reusable-*.yml`, auto-detecting project capabilities at runtime. See [Archetype Presets](PRESETS.md) for per-type flags.

| Workflow | Purpose | Auto-Detected Capabilities |
| :--- | :--- | :--- |
| `reusable-ci.yml` | Validation & Testing | `custom_components/` (Hassfest, HACS, quality scale, mypy, pytest), `frontend/package.json` (tsc, vitest, Brotli size budget), `go.mod`, `.csproj`, `render_readme.py --check`, `render_pages.py --check`, `sync_shared_base.py --check` |
| `reusable-linter.yml` | Code Quality | Ruff, Markdownlint, YAML/JSON lint |
| `reusable-release.yml` | Semantic / CalVer Releases | Auto-builds `frontend/package.json`, packages HACS zip, injects dynamic deprecation banners, updates changelogs |
| `reusable-deploy-docs.yml` | GitHub Pages Deployment | Builds Glassmorphic Pages (`pages.enabled: true`) via `render_pages.py` or falls back to `mkdocs build` |
| `reusable-template-sync-pr.yml` | Renovate Sync Materializer | Runs `fleet_template_sync.py --local` inside Renovate template PRs |
| `reusable-security-scanner.yml` | Security | CodeQL, secret/private-data diff guard |
| `workflow-health-watch.yml` | Self-Error Reporting | Scans failed runs across repos, filters out target-repo errors, and files deduplicated template-bug issues via `faserf-hermes-agent[bot]` |
