"""Tests for polyglot Jellyfin/.NET detection, ASP.NET .Result filtering, and sharding."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
if str(SUITE_ROOT / "scripts") not in sys.path:
    sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import swarm_review  # noqa: E402
import swarm_review_profiles  # noqa: E402
import swarm_review_scan  # noqa: E402


def _make_polyglot_jellyfin_repo(tmp_path: Path, *, num_cs_files: int = 4) -> Path:
    (tmp_path / "package.json").write_text(
        json.dumps({"name": "sample-jf", "private": True, "dependencies": {"@faserf/tokens": "^11.4.0"}}),
        encoding="utf-8",
    )
    plugin_dir = tmp_path / "Sample.Plugin"
    for sub in ("Controllers", "Providers", "Services", "Features", "Configuration", "Web"):
        (plugin_dir / sub).mkdir(parents=True, exist_ok=True)
    (plugin_dir / "Sample.Plugin.csproj").write_text(
        '<Project Sdk="Microsoft.NET.Sdk"><ItemGroup><PackageReference Include="Jellyfin.Controller" Version="12.4.0" /></ItemGroup></Project>',
        encoding="utf-8",
    )
    (plugin_dir / "Plugin.cs").write_text("public class Plugin {}\n", encoding="utf-8")
    (plugin_dir / "Configuration" / "configPage.html").write_text("<html><body></body></html>\n", encoding="utf-8")
    for idx in range(num_cs_files):
        (plugin_dir / "Services" / f"Svc{idx}.cs").write_text(f"public class Svc{idx} {{}}\n", encoding="utf-8")

    proxy_dir = tmp_path / "consumet-proxy"
    proxy_dir.mkdir()
    (proxy_dir / "package.json").write_text(
        json.dumps({"name": "consumet-proxy", "scripts": {"test": "node --test tests/*.test.js"}}),
        encoding="utf-8",
    )
    (proxy_dir / "index.js").write_text("module.exports = {};\n", encoding="utf-8")

    wf_dir = tmp_path / ".github" / "workflows"
    wf_dir.mkdir(parents=True)
    (wf_dir / "ci.yml").write_text("name: CI\non: push\n", encoding="utf-8")
    (tmp_path / "README.md").write_text("# Sample\n", encoding="utf-8")
    return tmp_path


def test_polyglot_jellyfin_verify_commands_and_proxy_detection(tmp_path: Path) -> None:
    repo = _make_polyglot_jellyfin_repo(tmp_path)
    profile = swarm_review_scan.detect_repo_profile(repo)

    assert "jellyfin-plugin" in profile["archetypes"]
    assert profile["subprojects"].get("consumet-proxy") == "node/proxy"
    cmds = profile["verify_commands"]
    assert "dotnet build -c Release" in cmds
    assert "dotnet test" in cmds
    assert "npm --prefix consumet-proxy run test" in cmds
    assert "npm test" not in cmds
    assert "npm run build" not in cmds


def test_aspnet_context_result_is_excluded_while_blocking_calls_flagged() -> None:
    jf_hits: list[str] = []
    eff_hits: list[str] = []
    ha_hits: list[str] = []

    def _add(bucket: list[str], rel: str, idx: int, note: str) -> None:
        bucket.append(f"{rel}:{idx}: {note}")

    false_positives = [
        "context.Result = new NotFoundResult();",
        "executed.Result = new BadRequestObjectResult(err);",
        "if (executed.Result is ObjectResult obj) return obj;",
        "var code = (executed.Result as ObjectResult)?.StatusCode;",
        "if (first.IsCompletedSuccessfully) return first.Result;",
        "if (t.Status == TaskStatus.RanToCompletion && !string.IsNullOrWhiteSpace(t.Result))",
        "filterContext.Result = new StatusCodeResult(403);",
    ]
    for i, line in enumerate(false_positives, 1):
        swarm_review_profiles.scan_specialist_line(
            "Filter.cs", ".cs", i, line,
            is_test=False, eff_hits=eff_hits, ha_hits=ha_hits, jf_hits=jf_hits, add_hit=_add,
        )
    assert jf_hits == []

    real_blocks = [
        "var data = client.GetStringAsync(url).Result;",
        "task.Wait();",
        "var value = LoadAsync().GetAwaiter().GetResult();",
    ]
    for i, line in enumerate(real_blocks, 1):
        swarm_review_profiles.scan_specialist_line(
            "Service.cs", ".cs", i, line,
            is_test=False, eff_hits=eff_hits, ha_hits=ha_hits, jf_hits=jf_hits, add_hit=_add,
        )
    assert len(jf_hits) == 3


def test_large_jellyfin_plugin_auto_promotes_to_deep_sharded(tmp_path: Path) -> None:
    repo = _make_polyglot_jellyfin_repo(tmp_path, num_cs_files=260)
    plan = swarm_review.plan_swarm_review(repo, pillars="all", mode="autopilot")

    assert plan["mode"] == "deep-sharded"
    surfaces = {s["surface"] for s in plan["surface_shards"]}
    assert {
        "dotnet-api-controllers",
        "dotnet-providers",
        "dotnet-services",
        "dotnet-features",
        "plugin-ui-web",
        "node-proxy",
        "ci-docs",
    }.issubset(surfaces)
    # Ensure shard paths are strictly disjoint
    seen_paths: list[str] = []
    for shard in plan["surface_shards"]:
        for p in shard["paths"]:
            assert p not in seen_paths, f"Duplicate path across shards: {p}"
            seen_paths.append(p)
