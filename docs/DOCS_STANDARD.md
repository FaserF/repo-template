# Documentation & README Standard

Public repositories in the `FaserF` ecosystem follow one unified, factual, English-only documentation standard enforced automatically by `scripts/check_docs_quality.py` inside `reusable-linter.yml` and `reusable-link-checker.yml`.

## 🎯 Goals

- **Factual & timeless intros:** Describe what the project does for users without hardcoded item counts or internal JSON schema versions.
- **Public audience first:** Keep `README.md` and `docs/index.md` approachable; put internal architecture, ports, ADB receivers, and bot commands in technical docs (`ARCHITECTURE.md`, `CONTRIBUTING.md`, `docs/reference/`).
- **Consistent design:** Clean logo/banner, uniform `flat-square` badges, working Quick Links, and standardized emoji-prefixed section headings.
- **Zero hype or meta prose:** Avoid marketing superlatives and internal capture/privacy disclaimers.

## 🏷️ Badge Standard

Use `style=flat-square` for all header badges (except `for-the-badge` sponsor buttons in `## ❤️ Support`):

- **CI:** `img.shields.io/github/actions/workflow/status/<owner>/<repo>/<workflow>.yml?label=CI&style=flat-square` (must match an existing file under `.github/workflows/` and the canonical repo slug).
- **Release:** `img.shields.io/github/v/release/<owner>/<repo>?style=flat-square` (use `github/last-commit/` if the repository has no releases).
- **License:** `img.shields.io/github/license/<owner>/<repo>?style=flat-square` (must match the actual `LICENSE` file).
- **Documentation / Demo:** `docs-Documentation-blue?style=flat-square` and `demo-Live_Demo-10b981?style=flat-square` when enabled.
- **Private repositories:** Never use dynamic `img.shields.io/github/` badges; use static `visibility-private` and license badges.
- **Never use:** `capsule-render`, static version badges, internal build-tooling labels (framework names or template versions), unencoded parentheses in badge URLs, or bot app links as docs badges.

## 📐 Standardized Headings

Use consistent leading emojis for top-level `## ` headings in `README.md`:

- `## 🧭 Quick Links`
- `## 📸 Showcase`
- `## ✨ Features`
- `## 🏗️ Architecture` / `## 🏗️ Overview`
- `## 🧩 Platforms & Plugins`
- `## 📥 Downloads`
- `## 🚀 Quickstart`
- `## 📦 Installation`
- `## ⚙️ Configuration`
- `## 🔌 Integrations & Protocols`
- `## 📖 Documentation`
- `## 🛠️ Troubleshooting`
- `## 🤝 Contributing`
- `## ❤️ Support`
- `## 📄 License`

## 🚦 Automated CI Rules

`scripts/check_docs_quality.py` runs as a blocking check in CI:

| Rule ID | Scope | Enforcement |
| :--- | :--- | :--- |
| `DOC001` | All public docs | English-only prose (flags German headings/sentences outside `docs/de/`). |
| `DOC002` | All public docs | Blocks meta, defensive, and screenshot-process disclaimers. |
| `DOC003` | All public docs | Blocks exaggerated marketing hype. |
| `DOC004` | `README.md`, `docs/index.md` | Blocks hardcoded schema versions, release tags, and item counts in intros. |
| `DOC005` | `README.md` | Blocks developer/bot/implementation jargon (move bot commands to `CONTRIBUTING.md`). |
| `BADGE001` | All public docs | Blocks retired, static, or malformed badge URLs. |
| `BADGE002` | All public docs | Verifies workflow badge filenames exist and repo slug matches canonical identity. |
| `BADGE003` | `README.md` | Requires `style=flat-square` on header badges. |
| `BADGE004` | Private repos | Blocks dynamic `img.shields.io/github/` badges. |
| `LINK001` | All public docs | Verifies relative file links exist. |
| `LINK002` | `README.md` | Verifies internal `#anchor` links match real headings. |
| `STYLE001` | `README.md` | Verifies H1 title, leading H2 emojis, and accurate license footer. |

## ⚙️ Configuration

Opt out of specific rules or paths in `.github/repo-config.yml` only when necessary:

```yaml
docs_quality:
  require_heading_emojis: true
  exclude:
    - "docs/legacy/*.md"
```

Flagship repositories with custom layouts set `readme.managed: false` while still passing `check_docs_quality.py` in CI.
