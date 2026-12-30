#!/usr/bin/env python3
"""Deterministic zero-LLM introspection and docs sync for type: ha-config repositories."""

from __future__ import annotations

import argparse
import ast
import re
from collections import Counter
from pathlib import Path
from typing import Any

import yaml

__version__ = "12.6.10"

AUTO_START_MARKER = "<!-- ha-docs:auto-start -->"
AUTO_END_MARKER = "<!-- ha-docs:auto-end -->"

_HA_TAGS = (
    "!secret",
    "!include",
    "!include_dir_list",
    "!include_dir_named",
    "!include_dir_merge_list",
    "!include_dir_merge_named",
    "!env_var",
)


class _HaSafeLoader(yaml.SafeLoader):
    """YAML SafeLoader that ignores Home Assistant custom tags."""


for _tag in _HA_TAGS:
    _HaSafeLoader.add_constructor(
        _tag,
        lambda loader, node, t=_tag: f"{t}:{loader.construct_scalar(node)}"
        if isinstance(node, yaml.ScalarNode)
        else t,
    )


def _load_ha_yaml(path: Path) -> Any:
    if not path.is_file():
        return None
    try:
        return yaml.load(
            path.read_text(encoding="utf-8-sig"),
            Loader=_HaSafeLoader,
        )  # nosec B506 - _HaSafeLoader subclasses yaml.SafeLoader
    except (OSError, yaml.YAMLError):
        return None


def _python_doc_summary(path: Path) -> str:
    try:
        tree = ast.parse(path.read_text(encoding="utf-8-sig"), filename=str(path))
        doc = ast.get_docstring(tree) or ""
        return doc.strip().splitlines()[0][:120] if doc.strip() else "Helper script"
    except (OSError, SyntaxError):
        return "Helper script"


def _escape_cell(text: str) -> str:
    return str(text).replace("|", r"\|").replace("\n", " ").strip()


def _automation_category(alias: str) -> str:
    if ":" in alias:
        prefix = alias.split(":", 1)[0].strip()
        if 1 <= len(prefix) <= 32:
            return prefix
    return "General"


def extract_ha_config_metadata(
    repo_root: Path, cfg: dict[str, Any]
) -> dict[str, Any]:
    """Extract factual HA configuration metadata directly from YAML/Python files."""
    ha_cfg = cfg.get("ha_config") if isinstance(cfg.get("ha_config"), dict) else {}
    config_data = _load_ha_yaml(repo_root / "configuration.yaml")
    config_dict = config_data if isinstance(config_data, dict) else {}

    top_domains = sorted(str(k) for k in config_dict)
    shell_commands = (
        sorted(str(k) for k in config_dict["shell_command"])
        if isinstance(config_dict.get("shell_command"), dict)
        else []
    )
    input_helpers: dict[str, int] = {}
    for key, val in config_dict.items():
        if str(key).startswith("input_") and isinstance(val, dict):
            input_helpers[str(key)] = len(val)

    raw_autos = _load_ha_yaml(repo_root / "automations.yaml")
    automations: list[dict[str, str]] = []
    cat_counts: Counter[str] = Counter()
    if isinstance(raw_autos, list):
        for item in raw_autos:
            if not isinstance(item, dict):
                continue
            alias = str(item.get("alias") or item.get("id") or "Unnamed").strip()
            aid = str(item.get("id") or "").strip()
            mode = str(item.get("mode") or "single").strip()
            cat = _automation_category(alias)
            cat_counts[cat] += 1
            automations.append(
                {"alias": alias, "id": aid, "mode": mode, "category": cat}
            )

    raw_scripts = _load_ha_yaml(repo_root / "scripts.yaml")
    ha_scripts: list[dict[str, str]] = []
    if isinstance(raw_scripts, dict):
        for slug, body in sorted(raw_scripts.items()):
            alias = (
                str(body.get("alias") or slug)
                if isinstance(body, dict)
                else str(slug)
            )
            mode = (
                str(body.get("mode") or "single")
                if isinstance(body, dict)
                else "single"
            )
            ha_scripts.append({"slug": str(slug), "alias": alias, "mode": mode})

    py_scripts: list[dict[str, str]] = []
    scripts_dir = repo_root / "scripts"
    if scripts_dir.is_dir():
        for py in sorted(scripts_dir.glob("*.py")):
            py_scripts.append(
                {"name": py.name, "summary": _python_doc_summary(py)}
            )

    template_files: list[str] = []
    template_sensor_count = 0
    tpl_dir = repo_root / "templates"
    if tpl_dir.is_dir():
        for tpl in sorted(tpl_dir.glob("*.y*ml")):
            template_files.append(tpl.name)
            parsed = _load_ha_yaml(tpl)
            if isinstance(parsed, list):
                for block in parsed:
                    if isinstance(block, dict):
                        for sect in ("sensor", "binary_sensor", "select", "number"):
                            if isinstance(block.get(sect), list):
                                template_sensor_count += len(block[sect])

    themes_dir = repo_root / "themes"
    themes = sorted(p.name for p in themes_dir.glob("*.y*ml")) if themes_dir.is_dir() else []

    dummy_dir = repo_root / "dummy_files"
    dummy_files = sorted(p.name for p in dummy_dir.iterdir() if p.is_file()) if dummy_dir.is_dir() else []

    versions = ha_cfg.get("versions") if isinstance(ha_cfg.get("versions"), list) else ["beta"]
    redaction_dummies = str(ha_cfg.get("redaction_dummies_file") or "")

    return {
        "top_domains": top_domains,
        "shell_commands": shell_commands,
        "input_helpers": input_helpers,
        "automations": automations,
        "automation_categories": cat_counts.most_common(),
        "ha_scripts": ha_scripts,
        "py_scripts": py_scripts,
        "template_files": template_files,
        "template_sensor_count": template_sensor_count,
        "themes": themes,
        "dummy_files": dummy_files,
        "ci_versions": [str(v) for v in versions],
        "redaction_dummies_file": redaction_dummies,
    }


def render_ha_config_readme_sections(
    info: dict[str, Any],
    repo_slug: str,
    *,
    docs_in_repo: bool = False,
) -> list[str]:
    """Render factual README Markdown sections for type: ha-config repositories."""
    ha_cfg = info.get("ha_config") or {}
    autos = ha_cfg.get("automations") or []
    cats = ha_cfg.get("automation_categories") or []
    ha_scripts = ha_cfg.get("ha_scripts") or []
    py_scripts = ha_cfg.get("py_scripts") or []
    tpl_files = ha_cfg.get("template_files") or []
    tpl_sensors = int(ha_cfg.get("template_sensor_count") or 0)
    themes = ha_cfg.get("themes") or []
    ci_versions = ", ".join(f"`{v}`" for v in (ha_cfg.get("ci_versions") or ["beta"]))
    dummies_file = ha_cfg.get("redaction_dummies_file") or ""
    input_total = sum((ha_cfg.get("input_helpers") or {}).values())

    snapshot = [
        "## 📊 Configuration Snapshot",
        "",
        "| Component | Count / Target | Details |",
        "| :--- | :---: | :--- |",
        f"| **Automations** | `{len(autos)}` | {'[Full catalog](docs/automations.md)' if docs_in_repo else '`automations.yaml`'} |",
        f"| **HA Scripts** | `{len(ha_scripts)}` | {'[Scripts catalog](docs/scripts.md)' if docs_in_repo else '`scripts.yaml`'} |",
        f"| **Python Helpers** | `{len(py_scripts)}` | `scripts/*.py` |",
        f"| **Templates** | `{len(tpl_files)}` files | `{tpl_sensors}` template entities |",
        f"| **Input Helpers** | `{input_total}` | Defined in `configuration.yaml` |",
        f"| **Themes** | `{len(themes)}` | `themes/*.yaml` |",
        f"| **CI Target** | {ci_versions} | Latest HA validation |",
    ]
    sections = ["\n".join(snapshot)]

    if cats:
        cat_lines = [
            "## 🤖 Top Automation Categories",
            "",
            "| Category | Count |",
            "| :--- | :---: |",
        ]
        for name, count in cats[:12]:
            cat_lines.append(f"| **{_escape_cell(name)}** | `{count}` |")
        if docs_in_repo:
            cat_lines.extend(["", "See [docs/automations.md](docs/automations.md) for the complete generated catalog."])
        sections.append("\n".join(cat_lines))

    if py_scripts:
        sc_lines = [
            "## 🧰 Python Scripts & Helpers",
            "",
            "| Script | Purpose |",
            "| :--- | :--- |",
        ]
        for item in py_scripts[:15]:
            sc_lines.append(f"| `{item['name']}` | {_escape_cell(item['summary'])} |")
        if docs_in_repo:
            sc_lines.extend(["", "See [docs/scripts.md](docs/scripts.md) for HA scripts and `shell_command` entries."])
        sections.append("\n".join(sc_lines))

    ci_lines = [
        "## 🔄 Architecture, Sync & CI",
        "",
        f"- **Validation Matrix:** Home Assistant {ci_versions} (zero-LLM deterministic checks).",
    ]
    if dummies_file:
        ci_lines.append(
            f"- **Redaction Dummies:** `[REDACTED_*]` tokens are substituted in CI from `{dummies_file}`."
        )
    ci_lines.append(
        "- **Secret Boundary:** Real secrets stay outside Git (no GitHub Gist or Repo Secret mirroring)."
    )
    if docs_in_repo:
        ci_lines.append(
            "- **Docs:** [Architecture](docs/architecture.md) · [CI & Sync](docs/ci-and-sync.md) · [Security](docs/security.md) · [Docs Hub](docs/index.md)"
        )
    sections.append("\n".join(ci_lines))

    sections.append(
        "## 🛠️ Troubleshooting\n\n"
        "- Inspect the **HA Config Check** workflow run logs for YAML/template validation errors.\n"
        f"- Open an issue at `https://github.com/{repo_slug}/issues` with relevant log output."
    )
    return sections


def _replace_auto_block(path: Path, body: str) -> bool:
    if not path.is_file():
        return False
    text = path.read_text(encoding="utf-8-sig")
    replacement = f"{AUTO_START_MARKER}\n{body.strip()}\n{AUTO_END_MARKER}"
    pattern = re.compile(
        re.escape(AUTO_START_MARKER) + r".*?" + re.escape(AUTO_END_MARKER),
        re.DOTALL,
    )
    if pattern.search(text):
        updated = pattern.sub(replacement, text, count=1)
    else:
        updated = text.rstrip() + "\n\n" + replacement + "\n"
    if updated == text:
        return False
    path.write_text(updated, encoding="utf-8")
    return True


def _build_automations_catalog(ha_cfg: dict[str, Any]) -> str:
    autos = ha_cfg.get("automations") or []
    cats = ha_cfg.get("automation_categories") or []
    lines = [f"**Total automations:** `{len(autos)}` across `{len(cats)}` categories.", ""]
    if cats:
        lines.extend(["| Category | Count |", "| :--- | :---: |"])
        for name, count in cats:
            lines.append(f"| **{_escape_cell(name)}** | `{count}` |")
        lines.append("")
    lines.extend(["| Category | Alias | Mode |", "| :--- | :--- | :---: |"])
    for item in sorted(autos, key=lambda x: (x["category"].lower(), x["alias"].lower())):
        lines.append(
            f"| {_escape_cell(item['category'])} | {_escape_cell(item['alias'])} | `{item['mode']}` |"
        )
    return "\n".join(lines)


def _build_scripts_catalog(ha_cfg: dict[str, Any]) -> str:
    ha_scripts = ha_cfg.get("ha_scripts") or []
    py_scripts = ha_cfg.get("py_scripts") or []
    shell_cmds = ha_cfg.get("shell_commands") or []
    lines = [
        f"**HA scripts:** `{len(ha_scripts)}` · **Python helpers:** `{len(py_scripts)}` · **Shell commands:** `{len(shell_cmds)}`",
        "",
        "### Python Helpers (`scripts/*.py`)",
        "",
        "| File | Summary |",
        "| :--- | :--- |",
    ]
    for item in py_scripts:
        lines.append(f"| `{item['name']}` | {_escape_cell(item['summary'])} |")
    if shell_cmds:
        lines.extend(["", "### `shell_command` Entries", ""])
        for name in shell_cmds:
            lines.append(f"- `shell_command.{name}`")
    if ha_scripts:
        lines.extend(["", "### Home Assistant Scripts (`scripts.yaml`)", "", "| Entity | Alias | Mode |", "| :--- | :--- | :---: |"])
        for item in ha_scripts:
            lines.append(f"| `script.{item['slug']}` | {_escape_cell(item['alias'])} | `{item['mode']}` |")
    return "\n".join(lines)


def sync_ha_config_docs(repo_root: Path, cfg: dict[str, Any]) -> list[Path]:
    """Update bounded auto-generated blocks in docs/automations.md and docs/scripts.md."""
    ha_cfg = extract_ha_config_metadata(repo_root, cfg)
    updated: list[Path] = []
    targets = (
        (repo_root / "docs" / "automations.md", _build_automations_catalog(ha_cfg)),
        (repo_root / "docs" / "scripts.md", _build_scripts_catalog(ha_cfg)),
    )
    for path, content in targets:
        if _replace_auto_block(path, content):
            updated.append(path)
    return updated


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync deterministic HA config docs catalogs.")
    parser.add_argument("--repo-root", default=".", help="Path to repository root.")
    parser.add_argument("--update-docs", action="store_true", help="Update docs/*.md auto-blocks.")
    args = parser.parse_args()
    root = Path(args.repo_root).resolve()
    cfg_path = next(
        (root / p for p in (".github/repo-config.yml", ".github/hermes-repo.yml") if (root / p).is_file()),
        None,
    )
    cfg = yaml.safe_load(cfg_path.read_text(encoding="utf-8-sig")) if cfg_path else {}
    if not isinstance(cfg, dict):
        cfg = {}
    if args.update_docs:
        changed = sync_ha_config_docs(root, cfg)
        for p in changed:
            print(f"Updated {p.relative_to(root)}")
        if not changed:
            print("No HA docs changes needed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
