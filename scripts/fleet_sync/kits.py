"""Copy-mode UI kit synchronisation (HA panel kit, addon-ui + pwa-core, Flutter tokens).

Copy-mode is only used for repositories that opt in via ``.github/repo-config.yml``
``frontend:`` (or that were previously marked in ``.github/template-sync.json``).
Repositories with a Node build should prefer the published ``@faserf/*`` packages.
"""

from __future__ import annotations

from pathlib import Path
from typing import Any

from .constants import FRONTEND_TEMPLATE_DIR
from .models import ChangeEntry, SyncChangeSet

PWA_CORE_PANEL_FILES = (
    "offline-queue.ts",
    "network-supervisor.ts",
    "performance-engine.ts",
    "favicon-status.ts",
)


def frontend_cfg(repo_cfg: dict[str, Any]) -> dict[str, Any]:
    """Return the ``frontend:`` mapping from repo-config (empty when missing)."""
    fe = repo_cfg.get("frontend")
    return fe if isinstance(fe, dict) else {}


def _token_pairs(template_root: Path, dest: Path) -> list[tuple[Path, Path]]:
    """Shared token CSS + self-hosted fonts copied next to every kit."""
    pairs: list[tuple[Path, Path]] = []
    tokens_dir = template_root / "shared-tokens"
    for css in ("faserf-tokens.css", "faserf-themes.css", "faserf-base.css"):
        src = tokens_dir / css
        if src.is_file():
            pairs.append((src, dest / css))
    fonts_src = tokens_dir / "fonts"
    if fonts_src.is_dir():
        for font_file in sorted(fonts_src.iterdir()):
            if font_file.is_file():
                pairs.append((font_file, dest / "fonts" / font_file.name))
    return pairs


def copy_pairs(
    pairs: list[tuple[Path, Path]],
    rel_root: Path,
    rel_prefix: str,
    note: str,
    changes: SyncChangeSet,
) -> None:
    """Copy ``(src, dst)`` pairs byte-exactly and record added/updated entries."""
    for src, dst in pairs:
        new_bytes = src.read_bytes()
        if dst.is_file() and dst.read_bytes() == new_bytes:
            continue
        action = "updated" if dst.is_file() else "added"
        dst.parent.mkdir(parents=True, exist_ok=True)
        dst.write_bytes(new_bytes)
        changes.scripts.append(
            ChangeEntry(
                name=f"{rel_prefix}{dst.relative_to(rel_root).as_posix()}",
                action=action,
                note=note,
            )
        )


def _scaffold_panel_if_missing(
    clone_path: Path, repo_cfg: dict[str, Any], changes: SyncChangeSet
) -> None:
    if (clone_path / "frontend" / "panel" / "src" / "index.ts").is_file():
        return
    cc_dir = clone_path / "custom_components"
    if not cc_dir.is_dir():
        return
    try:
        from scripts.scaffold_lib import scaffold_ha_panel
    except ImportError:
        from scaffold_lib import scaffold_ha_panel  # type: ignore[import-not-found,no-redef]

    fe = frontend_cfg(repo_cfg)
    for comp in sorted(cc_dir.iterdir()):
        if not (comp.is_dir() and (comp / "manifest.json").is_file()):
            continue
        raw_panel = fe.get("panel")
        panel_cfg: dict[str, Any] = raw_panel if isinstance(raw_panel, dict) else {}
        title = str(
            (repo_cfg.get("readme") or {}).get("title")
            or comp.name.replace("_", " ").title()
        )
        scaffolded = scaffold_ha_panel(
            clone_path,
            domain=comp.name,
            title=title,
            show_in_sidebar=bool(panel_cfg.get("show_in_sidebar", False)),
            icon=str(panel_cfg.get("icon") or "mdi:puzzle"),
            overwrite=False,
        )
        for rel in scaffolded:
            if not rel.startswith("frontend/shared/"):
                changes.scripts.append(
                    ChangeEntry(
                        name=rel, action="added", note="Scaffolded unified HA-UI panel"
                    )
                )
        return


def sync_frontend_ui_kit(
    clone_path: Path,
    prev_manifest: dict[str, Any],
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
    template_root: Path = FRONTEND_TEMPLATE_DIR,
) -> bool:
    """Sync the @faserf/ha-ui panel kit when opted in via ``frontend.mode: ha-panel``."""
    fe = frontend_cfg(repo_cfg)
    fe_enabled = bool(
        fe.get("enabled") is True and fe.get("mode", "ha-panel") == "ha-panel"
    )
    if not (fe_enabled or prev_manifest.get("has_frontend_panel") is True):
        return False
    if not template_root.is_dir():
        return True

    shared_dir = clone_path / "frontend" / "shared"
    pairs: list[tuple[Path, Path]] = []
    for root_file in ("ha-panel-shell.ts", "vite-repo-meta.ts"):
        src_p = template_root / root_file
        if src_p.is_file():
            pairs.append((src_p, shared_dir / root_file))
    ha_ui_src = template_root / "ha-ui"
    if ha_ui_src.is_dir():
        for src_file in sorted(ha_ui_src.rglob("*.ts")):
            if "dist" in src_file.parts or "node_modules" in src_file.parts:
                continue
            rel = src_file.relative_to(ha_ui_src)
            pairs.append((src_file, shared_dir / "ha-ui" / rel))
    pairs.extend(_token_pairs(template_root, shared_dir))
    # Lightweight pwa-core resilience sources (no Service Worker inside HA panels).
    pwa_src = template_root / "pwa-core" / "src"
    for fname in PWA_CORE_PANEL_FILES:
        cand = pwa_src / fname
        if cand.is_file():
            pairs.append((cand, shared_dir / "pwa-core" / fname))

    copy_pairs(
        pairs,
        shared_dir,
        "frontend/shared/",
        "Synced canonical @faserf/ha-ui panel kit from repo-template",
        changes,
    )
    if fe_enabled:
        _scaffold_panel_if_missing(clone_path, repo_cfg, changes)
    return True


def sync_addon_ui_kit(
    clone_path: Path,
    prev_manifest: dict[str, Any],
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
    template_root: Path = FRONTEND_TEMPLATE_DIR,
) -> bool:
    """Sync the React addon-ui kit, tokens and its ``@faserf/pwa-core`` dependency.

    Targets ``.shared/addon_ui/`` and ``.shared/pwa-core/`` (consumers alias
    ``@faserf/pwa-core`` to ``.shared/pwa-core/src/index.ts``).
    """
    fe = frontend_cfg(repo_cfg)
    fe_enabled = bool(fe.get("enabled") is True and fe.get("mode") == "addon-ui")
    if not (fe_enabled or prev_manifest.get("has_addon_ui") is True):
        return False
    addon_src = template_root / "addon-ui"
    if not addon_src.is_dir():
        return True

    shared_root = clone_path / ".shared"
    dest = shared_root / "addon_ui"
    pairs: list[tuple[Path, Path]] = [
        (f, dest / f.name) for f in sorted(addon_src.glob("*.ts*"))
    ]
    for extra in ("tailwind.css", "addon-ui.css"):
        cand = addon_src / extra
        if cand.is_file():
            pairs.append((cand, dest / extra))
    pairs.extend(_token_pairs(template_root, dest))
    copy_pairs(
        pairs,
        dest,
        ".shared/addon_ui/",
        "Synced canonical React addon-ui kit from repo-template",
        changes,
    )

    pwa_root = template_root / "pwa-core"
    pwa_dest = shared_root / "pwa-core"
    pwa_pairs: list[tuple[Path, Path]] = []
    if (pwa_root / "package.json").is_file():
        pwa_pairs.append((pwa_root / "package.json", pwa_dest / "package.json"))
    pwa_src = pwa_root / "src"
    if pwa_src.is_dir():
        for f in sorted(pwa_src.iterdir()):
            if f.is_file() and f.suffix in {".ts", ".js"}:
                pwa_pairs.append((f, pwa_dest / "src" / f.name))
    copy_pairs(
        pwa_pairs,
        pwa_dest,
        ".shared/pwa-core/",
        "Synced @faserf/pwa-core (addon-ui dependency) from repo-template",
        changes,
    )
    return True


def sync_flutter_tokens_kit(
    clone_path: Path,
    prev_manifest: dict[str, Any],
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
    template_root: Path = FRONTEND_TEMPLATE_DIR,
) -> bool:
    """Sync ``faserf_tokens.dart`` into Flutter repos when ``frontend.mode == 'flutter'``."""
    fe = frontend_cfg(repo_cfg)
    fe_enabled = bool(fe.get("enabled") is True and fe.get("mode") == "flutter")
    if not (fe_enabled or prev_manifest.get("has_flutter_tokens") is True):
        return False
    tokens_src = template_root / "shared-tokens" / "faserf_tokens.dart"
    if not tokens_src.is_file():
        return True

    rel_target = str(fe.get("flutter_tokens_path") or "lib/theme/faserf_tokens.dart")
    dst = clone_path / rel_target
    new_txt = tokens_src.read_text(encoding="utf-8")
    if not dst.is_file() or dst.read_text(encoding="utf-8") != new_txt:
        action = "updated" if dst.is_file() else "added"
        dst.parent.mkdir(parents=True, exist_ok=True)
        dst.write_text(new_txt, encoding="utf-8")
        changes.scripts.append(
            ChangeEntry(
                name=rel_target,
                action=action,
                note="Synced canonical FaserF Flutter design tokens from repo-template",
            )
        )
    return True
