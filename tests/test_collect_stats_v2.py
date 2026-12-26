"""Unit tests for unified v2 collect_stats.py and stats_meta.py."""

from __future__ import annotations

import json
import subprocess
from pathlib import Path

from scripts.collect_stats import collect_stats, main
from scripts.stats_meta import check_contributors_changed, collect_dependencies


def test_collect_stats_v2_languages_exclusions_and_addons(tmp_path: Path) -> None:
    (tmp_path / "VERSION").write_text("2.4.0\n", encoding="utf-8")
    # Kotlin/Android
    kt_test = tmp_path / "app" / "src" / "test" / "ExampleTest.kt"
    kt_test.parent.mkdir(parents=True)
    kt_test.write_text("class ExampleTest {\n  @Test fun one() {}\n  @Test fun two() {}\n}\n", encoding="utf-8")
    (tmp_path / "app" / "src" / "main" / "res").mkdir(parents=True)
    (tmp_path / "app" / "src" / "main" / "res" / "layout.xml").write_text("<LinearLayout/>\n", encoding="utf-8")
    # Rust
    rs_file = tmp_path / "src" / "lib.rs"
    rs_file.parent.mkdir(parents=True)
    rs_file.write_text("pub fn a() {}\n#[test]\nfn t1() {}\n#[tokio::test]\nasync fn t2() {}\n", encoding="utf-8")
    # Dart/Flutter + excluded generated files
    (tmp_path / "lib").mkdir()
    (tmp_path / "lib" / "main.dart").write_text("void main() {}\n", encoding="utf-8")
    (tmp_path / "lib" / "model.g.dart").write_text("// generated\n", encoding="utf-8")
    (tmp_path / "lib" / "model.freezed.dart").write_text("// freezed\n", encoding="utf-8")
    (tmp_path / ".dart_tool").mkdir()
    (tmp_path / ".dart_tool" / "cache.dart").write_text("// ignored\n", encoding="utf-8")
    # C#/.NET + excluded bin/obj
    (tmp_path / "net" / "bin").mkdir(parents=True)
    (tmp_path / "net" / "obj").mkdir(parents=True)
    (tmp_path / "net" / "bin" / "Gen.cs").write_text("class Gen {}\n", encoding="utf-8")
    (tmp_path / "net" / "obj" / "Tmp.cs").write_text("class Tmp {}\n", encoding="utf-8")
    (tmp_path / "net" / "ServiceTests.cs").write_text(
        "[Fact] public void A() {}\n[Theory] public void B() {}\n[TestMethod] public void C() {}\n",
        encoding="utf-8",
    )
    # Docker
    (tmp_path / "Dockerfile").write_text("FROM python:3.14\n", encoding="utf-8")
    (tmp_path / "docker-compose.yml").write_text("services:\n  app:\n    build: .\n", encoding="utf-8")
    # PowerShell with signature block
    (tmp_path / "scripts").mkdir()
    (tmp_path / "scripts" / "deploy.ps1").write_text(
        "Write-Host 'hi'\n# SIG # Begin signature block\n# MIID...\n# MIIC...\n# SIG # End signature block\n",
        encoding="utf-8",
    )
    # HA Add-on
    addon_dir = tmp_path / "addons" / "sample"
    addon_dir.mkdir(parents=True)
    (addon_dir / "config.yaml").write_text("name: Sample\nslug: sample\nversion: 1.0.0\n", encoding="utf-8")
    (addon_dir / "Dockerfile").write_text("FROM alpine:3.21\n", encoding="utf-8")

    stats = collect_stats(tmp_path)
    assert stats["version"] == "2.4.0"
    assert stats["addons_count"] == 1
    assert stats["code"]["by_group"]["kotlin"]["files"] == 2
    assert stats["code"]["by_group"]["rust"]["files"] == 1
    assert stats["code"]["by_group"]["dart"]["files"] == 1
    assert stats["code"]["by_group"]["dotnet"]["files"] == 1
    assert stats["code"]["by_group"]["docker"]["files"] == 3  # root + compose + addon
    assert stats["code"]["by_group"]["shell"]["lines"] == 1  # PS1 signature stripped
    assert stats["tests"]["files"] == 3  # Kotlin + Rust + C#
    assert stats["tests"]["cases"] == 7  # 2 + 2 + 3
    assert stats["tests"]["total"]["tests"] == 7
    assert stats["tests"]["total"]["cases"] == 7
    assert stats["code"]["backend"]["files"] + stats["code"]["frontend"]["files"] + stats["code"]["other"]["files"] == stats["code"]["total"]["files"]
    assert "commit_id" in stats and "commit_count" in stats and "generated_at" in stats


def test_stats_config_subareas_exclude_and_extra_outputs(tmp_path: Path) -> None:
    (tmp_path / ".github").mkdir()
    (tmp_path / ".github" / "stats-config.json").write_text(
        json.dumps(
            {
                "out": "web/src/stats.json",
                "backend_dirs": ["api"],
                "frontend_dirs": ["web"],
                "exclude_dirs": ["generated"],
                "extra_outputs": ["mirror/stats.json"],
                "subareas": {
                    "backend": {"Auth": r"auth/"},
                    "frontend": {"Dashboard": r"dashboard/"},
                },
            }
        ),
        encoding="utf-8",
    )
    (tmp_path / "api" / "auth").mkdir(parents=True)
    (tmp_path / "api" / "auth" / "login.py").write_text("x = 1\n", encoding="utf-8")
    (tmp_path / "web" / "dashboard").mkdir(parents=True)
    (tmp_path / "web" / "dashboard" / "index.tsx").write_text("export const A = 1;\n", encoding="utf-8")
    (tmp_path / "generated").mkdir()
    (tmp_path / "generated" / "skip.py").write_text("y = 2\n", encoding="utf-8")

    rc = main(["--repo-root", str(tmp_path), "--json"])
    assert rc == 0
    primary = json.loads((tmp_path / "web" / "src" / "stats.json").read_text(encoding="utf-8"))
    mirror = json.loads((tmp_path / "mirror" / "stats.json").read_text(encoding="utf-8"))
    assert primary == mirror
    assert primary["code"]["backend"]["subareas"]["Auth"]["files"] == 1
    assert primary["code"]["frontend"]["subareas"]["Dashboard"]["files"] == 1
    assert "skip.py" not in json.dumps(primary)


def test_collect_dependencies_multi_ecosystem(tmp_path: Path) -> None:
    (tmp_path / "requirements.txt").write_text("fastapi>=0.115.0\npytest==9.0.0\n", encoding="utf-8")
    (tmp_path / "pyproject.toml").write_text(
        '[project]\nname="x"\ndependencies=["httpx>=0.28"]\n', encoding="utf-8"
    )
    (tmp_path / "package.json").write_text(
        json.dumps({"dependencies": {"react": "^19.0.0"}, "devDependencies": {"vitest": "^3.0.0"}}),
        encoding="utf-8",
    )
    (tmp_path / "go.mod").write_text("module ex\nrequire github.com/pkg/errors v0.9.1\n", encoding="utf-8")
    (tmp_path / "Cargo.toml").write_text('[dependencies]\ntokio = { version = "1.40" }\n', encoding="utf-8")
    (tmp_path / "pubspec.yaml").write_text("dependencies:\n  flutter_lints: ^5.0.0\n", encoding="utf-8")
    (tmp_path / "gradle").mkdir()
    (tmp_path / "gradle" / "libs.versions.toml").write_text(
        '[versions]\njunit="4.13.2"\n[libraries]\njunit = { module = "junit:junit", version.ref = "junit" }\n',
        encoding="utf-8",
    )
    (tmp_path / "App.csproj").write_text(
        '<Project><ItemGroup><PackageReference Include="Serilog" Version="4.0.0" /></ItemGroup></Project>',
        encoding="utf-8",
    )

    deps = collect_dependencies(tmp_path)
    by_name = {d["name"]: d for d in deps}
    assert by_name["fastapi"]["category"] == "Core Framework"
    assert by_name["pytest"]["category"] == "Testing"
    assert by_name["httpx"]["category"] == "API / Connectivity"
    assert by_name["react"]["source"] == "npm"
    assert by_name["vitest"]["category"] == "Testing"
    assert by_name["github.com/pkg/errors"]["source"] == "go"
    assert by_name["tokio"]["source"] == "cargo"
    assert by_name["flutter_lints"]["source"] == "pub"
    assert by_name["junit:junit"]["version"] == "4.13.2"
    assert by_name["Serilog"]["source"] == "nuget"


def test_readme_contributors_deps_and_no_churn(tmp_path: Path) -> None:
    (tmp_path / "README.md").write_text(
        "# Demo\n\n<!-- STATS:START -->\nold\n<!-- STATS:END -->\n", encoding="utf-8"
    )
    (tmp_path / "app.py").write_text("print('ok')\n", encoding="utf-8")
    (tmp_path / "requirements.txt").write_text("uvicorn>=0.30.0\n", encoding="utf-8")
    subprocess.run(["git", "init"], cwd=tmp_path, check=True, capture_output=True)
    subprocess.run(["git", "config", "user.name", "demo-bot[bot]"], cwd=tmp_path, check=True)
    subprocess.run(
        ["git", "config", "user.email", "123+demo-bot[bot]@users.noreply.github.com"],
        cwd=tmp_path,
        check=True,
    )
    subprocess.run(["git", "add", "app.py"], cwd=tmp_path, check=True)
    subprocess.run(["git", "commit", "-m", "feat: init"], cwd=tmp_path, check=True, capture_output=True)

    out_json = tmp_path / "assets" / "project_stats.json"
    rc = main(
        [
            "--repo-root",
            str(tmp_path),
            "--json",
            "--out",
            str(out_json),
            "--contributors",
            "--update-fallback",
            "--deps",
            "--readme",
        ]
    )
    assert rc == 0
    contribs = json.loads((tmp_path / "assets" / "contributors.json").read_text(encoding="utf-8"))
    assert len(contribs) == 1
    assert contribs[0]["is_bot"] is True
    assert contribs[0]["username"] == "demo-bot[bot]"
    assert (tmp_path / "assets" / "contributors_fallback.json").is_file()
    assert (tmp_path / "assets" / "dependencies.json").is_file()
    readme = (tmp_path / "README.md").read_text(encoding="utf-8")
    assert "## 📊 Project Statistics" in readme
    assert "## 🧪 Test Statistics" in readme

    # Verify --no-churn skips rewrite when structurally unchanged (refresh once after README grew)
    main(["--repo-root", str(tmp_path), "--json", "--out", str(out_json)])
    old_data = json.loads(out_json.read_text(encoding="utf-8"))
    old_data["generated_at"] = "SENTINEL"
    out_json.write_text(json.dumps(old_data, indent=2) + "\n", encoding="utf-8")
    main(["--repo-root", str(tmp_path), "--json", "--out", str(out_json), "--no-churn"])
    assert json.loads(out_json.read_text(encoding="utf-8"))["generated_at"] == "SENTINEL"
    assert check_contributors_changed(contribs, [{"username": "demo-bot[bot]", "commit_count": 2, "name": "demo-bot[bot]", "email": "123+demo-bot[bot]@users.noreply.github.com", "profile_url": contribs[0]["profile_url"], "is_bot": True}]) is False


def test_readme_heading_fallback(tmp_path: Path) -> None:
    (tmp_path / "README.md").write_text(
        "# Demo\n\n## 📊 Project Statistics\n\nold\n\n## License\nMIT\n", encoding="utf-8"
    )
    (tmp_path / "main.py").write_text("x = 1\n", encoding="utf-8")
    main(["--repo-root", str(tmp_path), "--readme"])
    text = (tmp_path / "README.md").read_text(encoding="utf-8")
    assert "## 📊 Project Statistics" in text
    assert "## License" in text
    assert "old" not in text
