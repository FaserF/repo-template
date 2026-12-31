"""Guard against missing transitive sibling imports in reusable workflow curl blocks."""

from __future__ import annotations

import ast
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WF_DIR = ROOT / ".github" / "workflows"
SCRIPTS_DIR = ROOT / "scripts"


def _local_imports(script_name: str, known_scripts: set[str]) -> set[str]:
    path = SCRIPTS_DIR / f"{script_name}.py"
    if not path.is_file():
        return set()
    tree = ast.parse(path.read_text(encoding="utf-8"))
    found: set[str] = set()
    for node in ast.walk(tree):
        candidates: list[str] = []
        if isinstance(node, ast.ImportFrom) and node.module:
            parts = node.module.split(".")
            candidates.append(parts[1] if parts[0] == "scripts" and len(parts) > 1 else parts[0])
        elif isinstance(node, ast.Import):
            for alias in node.names:
                parts = alias.name.split(".")
                candidates.append(parts[1] if parts[0] == "scripts" and len(parts) > 1 else parts[0])
        for mod in candidates:
            if mod in known_scripts and mod != script_name:
                found.add(mod)
    return found


def test_reusable_workflow_curl_blocks_include_transitive_imports() -> None:
    """Every curl-based script download block must fetch all sibling script imports."""
    known_scripts = {p.stem for p in SCRIPTS_DIR.glob("*.py")}
    missing_entries: list[str] = []

    for wf in sorted(WF_DIR.glob("reusable-*.yml")):
        text = wf.read_text(encoding="utf-8")
        # Skip workflows that check out the full scripts/ directory rather than curling individual files.
        if "sparse-checkout: scripts" in text or "template-repo" in text:
            continue
        steps = re.split(r"(?m)^      - name:\s*", text)
        for step in steps[1:]:
            step_name = step.splitlines()[0].strip() if step.splitlines() else "<unnamed>"
            if "fetch_template_scripts.sh" in step:
                continue
            # Inspect each else-branch / curl block independently when a step has multiple checks.
            sub_blocks = re.split(r"(?m)^          \w+_CHECK=|^          README_RENDER=", step)
            for block in sub_blocks:
                downloaded = set(re.findall(r"/scripts/([A-Za-z0-9_]+)\.py", block))
                downloaded |= set(re.findall(r"\$BASE_RAW/([A-Za-z0-9_]+)\.py", block))
                if not downloaded or "curl " not in block:
                    continue
                queue = list(downloaded)
                seen: set[str] = set()
                while queue:
                    mod = queue.pop()
                    if mod in seen:
                        continue
                    seen.add(mod)
                    for dep in _local_imports(mod, known_scripts):
                        if dep not in downloaded:
                            missing_entries.append(
                                f"{wf.name} :: {step_name}: {mod}.py imports {dep}.py"
                            )
                        queue.append(dep)

    assert not missing_entries, "Missing transitive script downloads:\n" + "\n".join(
        sorted(set(missing_entries))
    )
