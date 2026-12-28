# Companion Add-on ↔ Integration Cross-Linking

Copy-ready templates for linking Home Assistant Apps (Add-ons) and their companion HACS integrations bidirectionally.

## Marker-Delimited Callout Block

Place this compact block inside paired `DOCS.md`, `README.md`, and `docs/addons/<slug>.md` files (managed automatically by `sync_companion_pairs.py`):

```markdown
<!-- companion:start -->
> **Paired Integration (Auto-installed companion):** [`FaserF/<integration-repo>`](https://faserf.github.io/<integration-repo>/) (domain `<domain>`) — [Docs](https://faserf.github.io/<integration-repo>/) · [Issues](https://github.com/FaserF/<integration-repo>/issues) · [Repository](https://github.com/FaserF/<integration-repo>) <!-- eco:keep --> · Auto-installed on startup.
<!-- companion:end -->
```

On the **integration** side (e.g. `docs/<feature>.md`), mirror the link back to the add-on:

```markdown
<!-- companion:start -->
> **Companion Home Assistant App (Add-on):** [`<addon-slug>`](https://faserf.github.io/hassio-addons/store/<addon-slug>/) in `FaserF/hassio-addons` ([Docs](https://faserf.github.io/hassio-addons/docs/addons/<addon-slug>/) · [YAML Configurator](https://faserf.github.io/hassio-addons/demo/?addon=<addon-slug>) · [Issues](https://github.com/FaserF/hassio-addons/issues?q=<addon-slug>)).
<!-- companion:end -->
```

## Manifest Schema (`docs/companion_pairs.yml`)

Store one declarative manifest per add-on repository as the single source of truth:

```yaml
pairs:
  - slug: my-addon
    dir: my-addon
    name: My Add-on
    integration_repo: FaserF/ha-my-addon
    integration_docs: https://faserf.github.io/ha-my-addon/
    domain: my_addon
    auto_install: true
    relationship: companion # companion | migration | dev_tool
    status: active          # active | deprecated | dev
    description: Short one-line description of how the integration connects to the add-on.
```

Keep each injected block concise (<= 6 lines) so paired `DOCS.md` and `README.md` files stay well below the 500-line limit.
