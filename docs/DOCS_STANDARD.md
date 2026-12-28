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

Use consistent leading emojis for top-level `##` headings in `README.md`:

- `## 🧭 Quick Links`
- `## 📸 Showcase`
- `## ✨ Features`
- `## 🏗️ Architecture` / `## 🏗️ Overview`
- `## 🧩 Platforms & Plugins`
- `## 📥 Downloads`
- `## 🚀 Quickstart`
- `## 📦 Installation`
- `## 🌐 FaserF Ecosystem`
- `## ⚙️ Configuration`
- `## 🔌 Integrations & Protocols`
- `## 📋 Setup Profiles`
- `## 🖥️ Hardware Recommendations`
- `## 📖 Documentation`
- `## 🛠️ Troubleshooting`
- `## 🤝 Contributing`
- `## ❤️ Support`
- `## 📄 License`

## 📋 Setup Profiles & Hardware Recommendations Standard

Multi-surface and self-hosted repositories document setup tiers in `SETUP.md` (with concise summaries and anchor links from `README.md`):

- **Recommended Setup table:** Cover every direct product interface and connector using sanitized placeholder domains (`*.example.com`, never private domains or Tailscale/RFC1918 IPs). Columns: `Component`, `Role & Capabilities`, `Interface / Protocol`, `Example Endpoint`, and `Notes`.
- **Minimum Generic Setup table:** Document the zero-dependency standalone baseline so new users understand what works immediately without external services.
- **Hardware Recommendations table:** Keep specs strictly generic (CPU/arch class, RAM, storage, network, codecs — **Minimum** vs. **Recommended**). Never reference private hostnames or personal machines.

## 🧩 Plugin Store & Plugin Documentation Standard

Repositories hosting Plugin Standard `v2.1` bundles (`plugins/`, legacy `v1.0`/`v2.0` dropped) follow strict store-facing documentation rules enforced by `scripts/validate_plugins.py`:

- **HA-Style Metadata:** Every `config.yaml` declares `integration_type` (`core_system`, `hub`, `service`, `device`, `virtual_app`, `assistant`, `source`), `iot_class`, and `quality_scale` (`internal`, `platinum`, `gold`, `silver`, `bronze`), plus `entities`, `actions`, and `events`.
- **`README.md`:** Non-stub overview (`>= 4` non-empty lines, `#` heading), concise capability summary, platform/availability bullets, and a link to `DOCS.md`.
- **`DOCS.md`:** Comprehensive store entry (`>= 10` non-empty lines, `#` heading, at least two `##` sections covering **Prerequisites & Setup / Installation** plus **Configuration Options** or **Usage**), 1:1 parity with `config.yaml` options and secrets, and sanitized placeholder URLs.
- **Internal System Plugins (`integration_type: core_system` or `quality_scale: internal`):** Must declare non-empty `actions` (`domain.action: description`) and include `## Entities & State`, `## Actions & Services`, and `## Diagnostics & Troubleshooting` sections in `DOCS.md`.
- **No placeholders or legacy names:** Reject `TODO`, `TBD`, unresolved `{{...}}` tokens, and retired brand names (`Smart Home Launcher` / `SmartHome Launcher`).
- **Deterministic Catalog:** Generate `docs/reference/plugins-catalog.md` directly from `plugins/repository.json` and `config.yaml` via `scripts/generate_plugins_catalog.py` (zero timestamps; verify with `--check` in CI).

## 🔗 Companion Add-on ↔ Integration Cross-Linking

When a Home Assistant App (Add-on) pairs with a HACS integration (or CI test target), keep links synchronized from a single declarative `docs/companion_pairs.yml` manifest:

- Generate a dedicated overview matrix (`docs/companion-matrix.md`) linked from `docs/index.md`.
- Inject compact marker-delimited `<!-- companion:start --> ... <!-- companion:end -->` callout blocks into each paired add-on's `DOCS.md`, `README.md`, and `docs/addons/<slug>.md` (and mirror back from the integration's docs).
- Copy-ready templates and manifest schema live in [`docs/references/companion-pairing-callout.md`](references/companion-pairing-callout.md).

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
| `LINK001` | All `.md`/`.mdx` | Verifies relative, reference-style, and HTML `<a>` links exist with exact filename case and no unescaped spaces. |
| `LINK002` | All `.md`/`.mdx` | Verifies same-file and cross-file `#anchor` links match real headings or explicit HTML `id`/`name` attributes. |
| `LINK003` | All `.md`/`.mdx` | Verifies self-repo `github.com/<slug>/(blob\|tree\|raw)/` and `raw.githubusercontent.com` URLs exist locally. |
| `LINK004` | All `.md`/`.mdx` | Verifies self-repo GitHub Pages and `/<repo>/...` site-root URLs resolve to valid doc routes or assets. |
| `LINK005` | `.pages.yml`, `.website.yml` | Verifies configured docs directories, hero/logo/screenshot images, and CTA/feature/quick-link routes exist. |
| `MEDIA001` | All `.md`/`.mdx` | Verifies local images and HTML `<img/source/video/iframe/embed/object>` embeds exist with exact case and no unescaped spaces. |
| `MEDIA002` | All `.md`/`.mdx` | Rejects 0-byte files, HTML error pages saved as images, and magic-byte mismatches (`.png`, `.jpg`, `.webp`, `.gif`, `.ico`, `.svg`, `.mp4`, `.webm`). |
| `MEDIA003` | All `.md`/`.mdx` | Rejects unsupported web/GitHub media formats (`.bmp`, `.tif`, `.tiff`, `.heic`, `.heif`, `.psd`, `.raw`, `.avi`, `.wmv`, `.flv`, `.mkv`). |
| `MEDIA004` | All `.md`/`.mdx` | Requires non-empty `alt` text on images (unless decorative) and caps referenced media at 5 MB (`docs_quality.max_image_mb`). |
| `MEDIA005` | All `.md`/`.mdx` | Flags unclosed code fences and empty or invalid Mermaid diagram blocks. |
| `CONTENT001` | All `.md`/`.mdx` | Flags empty or stub documents with fewer than 25 non-whitespace body characters. |
| `CONTENT002` | All `.md`/`.mdx` | Flags unresolved placeholders (`{{...}}`, `TBD`, `Lorem ipsum`, `Coming soon`, `[insert ...]`, `[TODO]`). |
| `CONTENT003` | All `.md`/`.mdx` | Flags unclosed or malformed YAML frontmatter. |
| `CONTENT004` | `docs/**/*.md(x)` | Flags orphaned docs not linked from `README.md`, `docs/index.md`, other docs, or `.pages.yml`/`.website.yml`. |
| `STYLE001` | `README.md` | Verifies H1 title, leading H2 emojis, and accurate license footer. |
| `ECO001` | All public `.md`/`.mdx` | Enforces canonical `faserf.github.io` docs & `hassio-addons/store/` URLs (exempts issues, releases, actions, discussions, commits, security, sponsors, HACS/Supervisor repo-add, `git clone`, `CHANGELOG.md`, and `<!-- eco:keep -->`). |

In addition, `reusable-pages.yml` runs `scripts/validate_ui_contract.mjs --mode pages --all-pages --check-assets` on the built Astro Starlight `dist/` directory (including `<a>`, `<link>`, `<script>`, `<img>`, `<source>`, `<video>`, `<video poster>`, and `<iframe>`) to block broken site routes and assets before deployment.

## ⚙️ Configuration

Opt out of specific rules or paths in `.github/repo-config.yml` only when necessary:

```yaml
docs_quality:
  require_heading_emojis: true
  max_image_mb: 5
  allow_orphan_docs: false
  orphan_ignore: []
  exclude:
    - "docs/legacy/*.md"
```

Flagship repositories with custom layouts set `readme.managed: false` while still passing `check_docs_quality.py` in CI.
