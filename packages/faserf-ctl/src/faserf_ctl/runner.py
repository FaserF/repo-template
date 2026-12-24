"""YAML E2E flow runner and JUnit XML reporter for faserf-ctl."""

from __future__ import annotations

import json
import logging
import os
import re
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml

from faserf_ctl.protocol import ControlClient, resolve_json_path

LOGGER = logging.getLogger(__name__)

_ENV_PATTERN = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)(?::-([^}]*))?\}")
_CRASH_PATTERNS = (
    "FATAL EXCEPTION",
    "ANR in ",
    "UncaughtException",
    "Exception in thread",
)


@dataclass(slots=True)
class StepResult:
    """Outcome of a single step within a YAML flow."""

    index: int
    kind: str
    status: str  # passed | failed | skipped
    duration_ms: float
    message: str = ""
    artifact: str | None = None


@dataclass(slots=True)
class FlowResult:
    """Outcome of an entire YAML flow."""

    name: str
    path: str
    status: str  # passed | failed | skipped
    duration_ms: float
    steps: list[StepResult] = field(default_factory=list)
    message: str = ""


@dataclass(slots=True)
class RunSummary:
    """Aggregate result across all executed flows."""

    flows: list[FlowResult] = field(default_factory=list)

    @property
    def passed(self) -> int:
        return sum(1 for f in self.flows if f.status == "passed")

    @property
    def failed(self) -> int:
        return sum(1 for f in self.flows if f.status == "failed")

    @property
    def skipped(self) -> int:
        return sum(1 for f in self.flows if f.status == "skipped")

    @property
    def ok(self) -> bool:
        return self.failed == 0

    def to_dict(self) -> dict[str, Any]:
        return {
            "ok": self.ok,
            "passed": self.passed,
            "failed": self.failed,
            "skipped": self.skipped,
            "flows": [
                {
                    "name": f.name,
                    "path": f.path,
                    "status": f.status,
                    "duration_ms": round(f.duration_ms, 2),
                    "message": f.message,
                    "steps": [
                        {
                            "index": s.index,
                            "kind": s.kind,
                            "status": s.status,
                            "duration_ms": round(s.duration_ms, 2),
                            "message": s.message,
                            "artifact": s.artifact,
                        }
                        for s in f.steps
                    ],
                }
                for f in self.flows
            ],
        }


def interpolate_env(value: Any, env: dict[str, str] | None = None) -> Any:
    """Recursively expand `${VAR}` and `${VAR:-default}` placeholders."""
    mapping = env if env is not None else dict(os.environ)
    if isinstance(value, str):

        def _replace(match: re.Match[str]) -> str:
            key = match.group(1)
            default = match.group(2)
            if key in mapping and mapping[key] != "":
                return mapping[key]
            return default if default is not None else match.group(0)

        return _ENV_PATTERN.sub(_replace, value)
    if isinstance(value, list):
        return [interpolate_env(item, mapping) for item in value]
    if isinstance(value, dict):
        return {k: interpolate_env(v, mapping) for k, v in value.items()}
    return value


def discover_flow_files(inputs: list[Path]) -> list[Path]:
    """Expand directories and files into an ordered list of YAML flow paths."""
    found: list[Path] = []
    for item in inputs:
        if item.is_dir():
            for child in sorted(item.rglob("*")):
                if child.is_file() and child.suffix.lower() in {".yml", ".yaml"}:
                    found.append(child)
        elif item.is_file():
            found.append(item)
    return found


def _missing_env_vars(raw: Any, env: dict[str, str]) -> list[str]:
    names = (
        [raw] if isinstance(raw, str) else list(raw) if isinstance(raw, list) else []
    )
    return [str(n) for n in names if not env.get(str(n))]


async def _execute_step(
    client: ControlClient,
    step: dict[str, Any],
    flow_out: Path,
    index: int,
    env: dict[str, str],
) -> StepResult:
    if len(step) != 1:
        return StepResult(
            index, "invalid", "failed", 0.0, "Step must have exactly 1 key"
        )
    kind, raw_spec = next(iter(step.items()))
    start = time.monotonic()

    if kind == "skip_if_env_missing":
        missing = _missing_env_vars(raw_spec, env)
        dt = (time.monotonic() - start) * 1000.0
        if missing:
            return StepResult(
                index, kind, "skipped", dt, f"Missing env vars: {', '.join(missing)}"
            )
        return StepResult(index, kind, "passed", dt)

    spec = interpolate_env(raw_spec, env)
    try:
        msg, artifact = await _dispatch_step(client, kind, spec, flow_out, index)
        dt = (time.monotonic() - start) * 1000.0
        return StepResult(index, kind, "passed", dt, msg, artifact)
    except Exception as exc:
        dt = (time.monotonic() - start) * 1000.0
        return StepResult(index, kind, "failed", dt, str(exc))


async def _dispatch_step(
    client: ControlClient,
    kind: str,
    spec: Any,
    flow_out: Path,
    index: int,
) -> tuple[str, str | None]:
    if kind == "navigate":
        route = spec if isinstance(spec, str) else str(spec["route"])
        sub = None if isinstance(spec, str) else spec.get("sub")
        resp = await client.navigate(route, sub)
    elif kind == "back":
        resp = await client.back()
    elif kind == "set":
        resp = await client.settings_set(str(spec["key"]), spec.get("value"))
    elif kind == "reset":
        key = (
            spec.get("key") if isinstance(spec, dict) else (str(spec) if spec else None)
        )
        resp = await client.settings_reset(key)
    elif kind == "action":
        action_id = spec if isinstance(spec, str) else str(spec["id"])
        args = {} if isinstance(spec, str) else dict(spec.get("args") or {})
        resp = await client.action(action_id, args)
    elif kind == "wait":
        resp = await client.wait(
            scope=str(spec.get("scope", "all")),
            path=str(spec["path"]),
            equals=spec.get("equals"),
            timeout_ms=int(spec.get("timeout_ms", spec.get("timeoutMs", 5000))),
        )
    elif kind == "assert_state":
        return await _step_assert_state(client, spec)
    elif kind == "snapshot":
        return await _step_snapshot(client, spec, flow_out, index)
    elif kind == "expect_no_crash":
        return await _step_expect_no_crash(client, spec)
    else:
        raise ValueError(f"Unsupported step kind: {kind}")

    if not resp.ok:
        err = f"{resp.error.code}: {resp.error.message}" if resp.error else "failed"
        raise RuntimeError(f"{kind} failed: {err}")
    return "", None


async def _step_assert_state(
    client: ControlClient, spec: dict[str, Any]
) -> tuple[str, str | None]:
    scope = str(spec.get("scope", "all"))
    path = str(spec["path"])
    resp = await client.state(scope)
    if not resp.ok:
        err = f"{resp.error.code}: {resp.error.message}" if resp.error else "failed"
        raise RuntimeError(f"state({scope}) failed: {err}")
    found, actual = resolve_json_path(resp.data, path)
    if "exists" in spec:
        want = bool(spec["exists"])
        if found != want:
            raise AssertionError(f"{scope}.{path} exists={found}, expected {want}")
    if "equals" in spec and actual != spec["equals"]:
        raise AssertionError(
            f"{scope}.{path} == {actual!r}, expected {spec['equals']!r}"
        )
    if "not_equals" in spec and actual == spec["not_equals"]:
        raise AssertionError(f"{scope}.{path} unexpectedly equal to {actual!r}")
    if "contains" in spec:
        needle = spec["contains"]
        if actual is None or (
            isinstance(actual, (str, list, dict)) and needle not in actual
        ):
            raise AssertionError(
                f"{scope}.{path} ({actual!r}) does not contain {needle!r}"
            )
    return "", None


async def _step_snapshot(
    client: ControlClient, spec: Any, flow_out: Path, index: int
) -> tuple[str, str | None]:
    flow_out.mkdir(parents=True, exist_ok=True)
    name = (
        spec if isinstance(spec, str) else str(spec.get("name") or f"step-{index:02d}")
    )
    req_path = spec.get("path") if isinstance(spec, dict) else None
    local_target = flow_out / (name if "." in name else f"{name}.png")
    resp = await client.snapshot(str(req_path or local_target))
    if not resp.ok:
        err = f"{resp.error.code}: {resp.error.message}" if resp.error else "failed"
        raise RuntimeError(f"snapshot failed: {err}")
    artifact_path: str | None = None
    if isinstance(resp.data, dict):
        remote = (
            resp.data.get("remotePath")
            or resp.data.get("file")
            or resp.data.get("path")
        )
        if isinstance(remote, str) and remote:
            pulled = await client.transport.pull_file(remote, str(local_target))
            artifact_path = pulled or remote
    return "", artifact_path


async def _step_expect_no_crash(
    client: ControlClient, spec: Any
) -> tuple[str, str | None]:
    tail = int(spec.get("tail", 200)) if isinstance(spec, dict) else 200
    level = spec.get("level") if isinstance(spec, dict) else None
    resp = await client.logs(tail=tail, level=level)
    if not resp.ok:
        err = f"{resp.error.code}: {resp.error.message}" if resp.error else "failed"
        raise RuntimeError(f"logs failed: {err}")
    text = json.dumps(resp.data, ensure_ascii=False)
    for marker in _CRASH_PATTERNS:
        if marker in text:
            raise AssertionError(f"Crash marker detected in logs: {marker}")
    return "", None


async def run_flows(
    client: ControlClient,
    flow_paths: list[Path],
    *,
    out_dir: Path | None = None,
    junit_path: Path | None = None,
    env: dict[str, str] | None = None,
) -> RunSummary:
    """Execute all YAML flows sequentially and emit JSON/JUnit reports."""
    effective_env = env if env is not None else dict(os.environ)
    resolved_out = out_dir or Path(".e2e-out")
    resolved_out.mkdir(parents=True, exist_ok=True)
    summary = RunSummary()

    for path in discover_flow_files(flow_paths):
        start = time.monotonic()
        raw_doc = yaml.safe_load(path.read_text(encoding="utf-8"))
        if not isinstance(raw_doc, dict):
            summary.flows.append(
                FlowResult(
                    path.stem, str(path), "failed", 0.0, message="Invalid YAML root"
                )
            )
            continue
        name = str(raw_doc.get("name") or path.stem)
        missing = _missing_env_vars(raw_doc.get("skip_if_env_missing"), effective_env)
        if missing:
            summary.flows.append(
                FlowResult(
                    name,
                    str(path),
                    "skipped",
                    (time.monotonic() - start) * 1000.0,
                    message=f"Missing env vars: {', '.join(missing)}",
                )
            )
            continue

        steps_raw = raw_doc.get("steps") or []
        flow_out = resolved_out / re.sub(r"[^A-Za-z0-9_.-]+", "_", name)
        step_results: list[StepResult] = []
        flow_status = "passed"
        flow_msg = ""

        for idx, step in enumerate(steps_raw, start=1):
            if not isinstance(step, dict):
                step_results.append(
                    StepResult(idx, "invalid", "failed", 0.0, "Non-dict step")
                )
                flow_status = "failed"
                flow_msg = f"Step {idx}: non-dict step"
                break
            res = await _execute_step(client, step, flow_out, idx, effective_env)
            step_results.append(res)
            if res.status == "skipped":
                flow_status = "skipped"
                flow_msg = res.message
                break
            if res.status == "failed":
                flow_status = "failed"
                flow_msg = f"Step {idx} ({res.kind}): {res.message}"
                break

        summary.flows.append(
            FlowResult(
                name=name,
                path=str(path),
                status=flow_status,
                duration_ms=(time.monotonic() - start) * 1000.0,
                steps=step_results,
                message=flow_msg,
            )
        )

    (resolved_out / "summary.json").write_text(
        json.dumps(summary.to_dict(), indent=2) + "\n", encoding="utf-8"
    )
    if junit_path is not None:
        write_junit_xml(summary, junit_path)
    return summary


def write_junit_xml(summary: RunSummary, dest: Path) -> None:
    """Write a standard JUnit XML report for CI test publishers."""
    dest.parent.mkdir(parents=True, exist_ok=True)
    suite = ET.Element(
        "testsuite",
        attrib={
            "name": "faserf-ctl",
            "tests": str(len(summary.flows)),
            "failures": str(summary.failed),
            "skipped": str(summary.skipped),
        },
    )
    for flow in summary.flows:
        case = ET.SubElement(
            suite,
            "testcase",
            attrib={
                "classname": "faserf_ctl.flows",
                "name": flow.name,
                "time": f"{flow.duration_ms / 1000.0:.3f}",
            },
        )
        if flow.status == "failed":
            fail = ET.SubElement(
                case, "failure", attrib={"message": flow.message or "failed"}
            )
            fail.text = flow.message
        elif flow.status == "skipped":
            ET.SubElement(
                case, "skipped", attrib={"message": flow.message or "skipped"}
            )
    tree = ET.ElementTree(suite)
    ET.indent(tree, space="  ")
    tree.write(dest, encoding="utf-8", xml_declaration=True)
