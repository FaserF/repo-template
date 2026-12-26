"""Static & read-only live-drift scanners for Home Assistant ha-config repos."""

from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Any

_SECRET_REF_RE = re.compile(r"!secret\s+([a-zA-Z0-9_]+)")
_INCLUDE_REF_RE = re.compile(r"!include(?:_dir_list|_dir_merge_list|_dir_named|_dir_merge_named)?\s+([^\s#]+)")
_SHELL_CFG_PY_RE = re.compile(r"/config/([a-zA-Z0-9_./-]+\.(?:py|sh))")
_REDACTED_RE = re.compile(r"\[REDACTED_[A-Z0-9_]*\]")
_INPUT_HELPER_RE = re.compile(r"^(input_boolean|input_text|input_number|input_select|input_datetime):\s*$")
_UNGUARDED_AS_DT_RE = re.compile(r"\|\s*as_datetime\b(?!\s*\()")
_STRPTIME_RE = re.compile(r"strptime\s*\(([^)]+)\)")
_STATE_TRIG_BLOCK_RE = re.compile(r"(?:-\s*(?:trigger|platform):\s*state\b[\s\S]{0,360}?)(?=\n\s*-\s*(?:trigger|platform):|\n\S|\Z)")
_ENTITY_REF_RE = re.compile(
    r"\b(?:automation|binary_sensor|button|calendar|camera|climate|cover|device_tracker|"
    r"fan|group|input_boolean|input_button|input_datetime|input_number|input_select|input_text|"
    r"light|lock|media_player|number|person|remote|scene|script|select|sensor|switch|"
    r"text|timer|todo|update|vacuum|weather)\.[a-z0-9_]+\b"
)
_MAX_HA_HITS = 25


def _push(bucket: list[str], rel: str, line_no: int, msg: str) -> None:
    if len(bucket) < _MAX_HA_HITS:
        bucket.append(f"{rel}:{line_no}: {msg[:110]}" if line_no > 0 else f"{rel}: {msg[:110]}")


def _load_fake_secret_keys(root: Path) -> set[str]:
    fake_path = root / "secrets.fake.yaml"
    if not fake_path.is_file():
        return set()
    keys: set[str] = set()
    for line in fake_path.read_text(encoding="utf-8", errors="replace").splitlines():
        m = re.match(r"^([a-zA-Z0-9_]+)\s*:", line)
        if m:
            keys.add(m.group(1))
    return keys


def _load_repo_dummy_files(root: Path) -> set[str]:
    cfg_path = root / ".github" / "repo-config.yml"
    if not cfg_path.is_file():
        return set()
    text = cfg_path.read_text(encoding="utf-8", errors="replace")
    found: set[str] = set()
    for m in re.finditer(r"['\"]?([a-zA-Z0-9_.-]+\.(?:json|yaml|yml|pem|crt|key))['\"]?", text):
        found.add(m.group(1))
    return found


def scan_ha_config_repo(root: Path, buckets: dict[str, list[str]]) -> None:
    """Run deterministic static checks tailored to ha-config repositories."""
    cfg_file = root / "configuration.yaml"
    if not cfg_file.is_file():
        return
    fake_keys = _load_fake_secret_keys(root)
    dummy_files = _load_repo_dummy_files(root)
    yaml_files = [
        p
        for p in sorted(root.rglob("*.yaml"))
        if ".git" not in p.parts and "node_modules" not in p.parts and p.name != "secrets.fake.yaml"
    ]
    used_secrets: set[str] = set()

    for yp in yaml_files:
        rel = yp.relative_to(root).as_posix()
        text = yp.read_text(encoding="utf-8", errors="replace")
        lines = text.splitlines()
        in_helper_section = False

        for idx, line in enumerate(lines, 1):
            stripped = line.strip()
            if stripped.startswith("#"):
                continue
            if _REDACTED_RE.search(line):
                _push(buckets["bugs-logic-flow"], rel, idx, f"redacted placeholder corrupts YAML/runtime: {stripped[:65]}")
            for sm in _SECRET_REF_RE.finditer(line):
                sk = sm.group(1)
                used_secrets.add(sk)
                if rel == "automations.yaml":
                    _push(buckets["ha-live-ops"], rel, idx, f"!secret '{sk}' inside automations.yaml breaks GUI editor")
            if rel == "configuration.yaml":
                if _INPUT_HELPER_RE.match(line):
                    in_helper_section = True
                elif line and not line[0].isspace() and not line.startswith("---"):
                    in_helper_section = False
                elif in_helper_section and stripped.startswith("initial:"):
                    _push(buckets["bugs-logic-flow"], rel, idx, f"initial: wipes persisted helper state on restart: {stripped}")
                for im in _INCLUDE_REF_RE.finditer(line):
                    target = im.group(1).strip("'\"")
                    if target in dummy_files:
                        continue
                    if not (root / target).exists():
                        _push(buckets["feature-parity"], rel, idx, f"missing !include target: {target}")
                for pm in _SHELL_CFG_PY_RE.finditer(line):
                    script_rel = pm.group(1)
                    if not (root / script_rel).exists():
                        _push(buckets["feature-parity"], rel, idx, f"shell_command references missing file /config/{script_rel}")
            if _UNGUARDED_AS_DT_RE.search(line):
                _push(buckets["bugs-logic-flow"], rel, idx, "unguarded | as_datetime (use | as_datetime(none))")
            for spm in _STRPTIME_RE.finditer(line):
                if spm.group(1).count(",") < 2:
                    _push(buckets["bugs-logic-flow"], rel, idx, "unguarded strptime() missing 3rd default argument")

        if rel == "automations.yaml":
            for blk in _STATE_TRIG_BLOCK_RE.finditer(text):
                body = blk.group(0)
                if re.search(r"^\s+to:", body, re.M) and not re.search(r"^\s+(?:from|not_from):", body, re.M):
                    ln = text[: blk.start()].count("\n") + 1
                    _push(buckets["ha-live-ops"], rel, ln, "state trigger with to: missing from:/not_from: guard")

    missing_fake = sorted(k for k in used_secrets if k not in fake_keys)
    for sk in missing_fake[:10]:
        _push(buckets["ci-tests-coverage"], "secrets.fake.yaml", 0, f"missing fake secret key for '!secret {sk}'")


def run_ha_live_sync_audit(root: Path, ha_adapter: dict[str, Any], *, timeout_s: int = 30) -> dict[str, Any]:
    """Read-only git-vs-live /config drift and entity-registry cross-check via SSH."""
    warnings: list[str] = []
    check_tool = str(ha_adapter.get("check_config_tool") or "")
    if "_dev_" in check_tool.lower() or "-dev-" in check_tool.lower():
        warnings.append(
            f"live_adapters.ha.check_config_tool points to DEV tool '{check_tool}' instead of prod 'ha core check'."
        )
    host = str(ha_adapter.get("ssh_host") or "ha").strip()
    if not host:
        return {"ok": False, "warnings": warnings, "error": "no ha ssh_host configured"}

    try:
        from ssh_client import ssh_exec
    except ImportError as exc:
        return {"ok": False, "warnings": warnings, "error": str(exc)}

    remote_py = (
        "python3 -c 'import hashlib,json,re;from pathlib import Path;"
        "c=Path(\"/config\");"
        "files=[p for p in [c/\"configuration.yaml\",c/\"automations.yaml\",c/\"scripts.yaml\",c/\"groups.yaml\",c/\"ui-lovelace.yaml\"] if p.is_file()];"
        "[files.extend(sorted((c/d).glob(\"*.y*\"))) for d in (\"scripts\",\"templates\",\"sensor\",\"switch\") if (c/d).is_dir()];"
        "hashes={str(p.relative_to(c)):hashlib.sha256(p.read_bytes()).hexdigest()[:16] for p in files};"
        "er=json.loads((c/\".storage/core.entity_registry\").read_text())[\"data\"][\"entities\"];"
        "ids=sorted(e[\"entity_id\"] for e in er);"
        "dis=sorted(e[\"entity_id\"] for e in er if e.get(\"disabled_by\"));"
        "print(json.dumps({\"hashes\":hashes,\"entity_count\":len(ids),\"disabled_count\":len(dis)}))'"
    )
    res = ssh_exec(host, remote_py, timeout_s=timeout_s)
    if not res.get("ok"):
        return {"ok": False, "warnings": warnings, "error": str(res.get("output") or res.get("error") or "ssh failed")[:240]}
    try:
        live = json.loads(str(res.get("output") or "{}").strip().splitlines()[-1])
    except (json.JSONDecodeError, IndexError) as exc:
        return {"ok": False, "warnings": warnings, "error": f"invalid live JSON: {exc}"}

    import hashlib

    live_hashes: dict[str, str] = live.get("hashes") or {}
    local_hashes: dict[str, str] = {}
    for rel in list(live_hashes.keys()) + ["configuration.yaml", "automations.yaml", "scripts.yaml", "groups.yaml", "ui-lovelace.yaml"]:
        lp = root / rel
        if lp.is_file():
            local_hashes[rel] = hashlib.sha256(lp.read_bytes()).hexdigest()[:16]
    for d in ("scripts", "templates", "sensor", "switch"):
        dp = root / d
        if dp.is_dir():
            for lp in sorted(dp.glob("*")):
                if lp.is_file() and lp.suffix in (".py", ".yaml", ".yml"):
                    local_hashes[lp.relative_to(root).as_posix()] = hashlib.sha256(lp.read_bytes()).hexdigest()[:16]

    only_on_live = sorted(set(live_hashes) - set(local_hashes))
    only_in_git = sorted(set(local_hashes) - set(live_hashes))
    drifted = sorted(k for k in set(live_hashes) & set(local_hashes) if live_hashes[k] != local_hashes[k])
    return {
        "ok": True,
        "host": host,
        "warnings": warnings,
        "only_on_live": only_on_live[:30],
        "only_in_git": only_in_git[:30],
        "content_drifted": drifted[:30],
        "entity_count": live.get("entity_count", 0),
        "disabled_count": live.get("disabled_count", 0),
    }
