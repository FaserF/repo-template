# FaserF Repo Template Documentation

Universal repository template, modular CI/CD workflows, Renovate single-PR sync, and Glassmorphic UI kits for **Home Assistant Integrations**, **Home Assistant Apps (Add-ons)**, **Standalone Services**, **Python/Go/Node**, and **Android Apps**.

## Key Capabilities

- **Modular CI & Release Workflows**: Auto-detects Home Assistant (`hassfest`, `hacs/action`, `pytest`), Docker/Add-ons, Python, Go, Node/TypeScript frontends, and .NET ([CI Workflows](CI_WORKFLOWS.md)).
- **Renovate Single-PR Sync**: Tracks `FaserF/repo-template` SemVer releases and materializes workflows, scripts, frontend kits, `README.md`, `FUNDING.yml`, and `ISSUE_TEMPLATE`s in one PR ([Renovate Sync](RENOVATE_SYNC.md)).
- **Universal README & Glassmorphic GitHub Pages**: Best-of-fleet README sections with foolproof HTML markers plus an opt-in Revera-inspired GitHub Pages generator ([Configuration](CONFIGURATION.md)).
- **Dual-Framework UI Kits**: Shared `Lit 3` HA Integration panels (`ha-ui`) and `React 19` Add-on UIs (`addon-ui`), including reusable Chat/Stream components ([Frontend UI Kits](FRONTEND_UI.md)).
- **Ready-to-Use Archetype Presets**: Copy-paste `.github/hermes-repo.yml` templates for every project type ([Archetype Presets](PRESETS.md)).
- **Template Drift Guard**: Automatically protects template-managed files from accidental edits ([Template Drift Guard](TEMPLATE_DRIFT.md)).
