"""Unit tests for scripts/release_fast_preflight.py."""

from __future__ import annotations

import json
import subprocess
from pathlib import Path

from scripts import release_fast_preflight


def _init_git(repo: Path) -> None:
    subprocess.run(["git", "init", "-q"], cwd=repo, check=True)
    subprocess.run(["git", "add", "."], cwd=repo, check=True)


def test_fast_preflight_passes_valid_ha_repo(tmp_path: Path) -> None:
    cc = tmp_path / "custom_components" / "cevlon"
    cc.mkdir(parents=True)
    (cc / "manifest.json").write_text(json.dumps({"domain": "cevlon"}), encoding="utf-8")
    gh_wf = tmp_path / ".github" / "workflows"
    gh_wf.mkdir(parents=True)
    (tmp_path / ".github" / "repo-config.yml").write_text(
        "type: ha-integration\nha_integration:\n  domain: cevlon\n",
        encoding="utf-8",
    )
    (gh_wf / "release.yml").write_text(
        "permissions:\n  contents: write\n  issues: write\njobs:\n  r:\n    uses: FaserF/repo-template/.github/workflows/reusable-release.yml@v12\n",
        encoding="utf-8",
    )
    _init_git(tmp_path)
    ok, issues = release_fast_preflight.run_fast_preflight(tmp_path)
    assert ok, issues


def test_fast_preflight_catches_domain_mismatch_and_missing_issues_write(tmp_path: Path) -> None:
    cc = tmp_path / "custom_components" / "cevlon"
    cc.mkdir(parents=True)
    (cc / "manifest.json").write_text(json.dumps({"domain": "cevlon"}), encoding="utf-8")
    gh_wf = tmp_path / ".github" / "workflows"
    gh_wf.mkdir(parents=True)
    (tmp_path / ".github" / "repo-config.yml").write_text(
        "ha_integration:\n  domain: old_domain\n",
        encoding="utf-8",
    )
    (gh_wf / "release.yml").write_text(
        "permissions:\n  contents: write\njobs:\n  r:\n    uses: FaserF/repo-template/.github/workflows/reusable-release.yml@v12\n",
        encoding="utf-8",
    )
    _init_git(tmp_path)
    ok, issues = release_fast_preflight.run_fast_preflight(tmp_path)
    assert not ok
    assert any("old_domain" in msg for msg in issues)
    assert any("issues: write" in msg for msg in issues)


def test_fast_preflight_catches_over_500_lines(tmp_path: Path) -> None:
    big = tmp_path / "big.ts"
    big.write_text("\n".join(f"export const x{i} = {i};" for i in range(510)) + "\n", encoding="utf-8")
    _init_git(tmp_path)
    ok, issues = release_fast_preflight.run_fast_preflight(tmp_path)
    assert not ok
    assert any("big.ts" in msg and "500" in msg for msg in issues)


def test_fast_preflight_valid_composite_action(tmp_path: Path) -> None:
    act = tmp_path / ".github" / "actions" / "good"
    act.mkdir(parents=True)
    (act / "action.yml").write_text(
        "name: Good\n"
        "inputs:\n"
        "  path:\n"
        "    default: ''\n"
        "runs:\n"
        "  using: composite\n"
        "  steps:\n"
        "    - name: Hello\n"
        "      shell: bash\n"
        "      run: echo ok\n",
        encoding="utf-8",
    )
    _init_git(tmp_path)
    ok, issues = release_fast_preflight.run_fast_preflight(tmp_path)
    assert ok, issues


def test_fast_preflight_catches_bad_composite_action(tmp_path: Path) -> None:
    act = tmp_path / ".github" / "actions" / "bad"
    act.mkdir(parents=True)
    (act / "action.yml").write_text(
        "name: Bad\n"
        "inputs:\n"
        "  sdk_cache_paths:\n"
        "    default: '${{ env.ANDROID_SDK_ROOT }}/platforms'\n"
        "runs:\n"
        "  using: composite\n"
        "  steps:\n"
        "    - name: MissingShell\n"
        "      run: echo oops\n",
        encoding="utf-8",
    )
    _init_git(tmp_path)
    ok, issues = release_fast_preflight.run_fast_preflight(tmp_path)
    assert not ok
    assert any("disallowed context expression" in msg for msg in issues)
    assert any("without explicit 'shell'" in msg for msg in issues)


def test_fast_preflight_catches_desktop_jdk_imports_in_android_packages(tmp_path: Path) -> None:
    bad_dir = tmp_path / "android-packages" / "cast-core" / "src" / "main" / "kotlin" / "pkg"
    bad_dir.mkdir(parents=True)
    bad_kt = bad_dir / "Bad.kt"
    bad_kt.write_text(
        "package pkg\n"
        "import com.sun.net.httpserver.HttpServer\n"
        "import java.net.http.HttpClient\n",
        encoding="utf-8",
    )
    _init_git(tmp_path)
    ok, issues = release_fast_preflight.run_fast_preflight(tmp_path)
    assert not ok
    assert any("com.sun.net.httpserver.HttpServer" in msg for msg in issues)
    assert any("java.net.http.HttpClient" in msg for msg in issues)

    bad_kt.write_text("package pkg\nimport java.net.HttpURLConnection\n", encoding="utf-8")
    ok_clean, issues_clean = release_fast_preflight.run_fast_preflight(tmp_path)
    assert ok_clean, issues_clean


def test_fast_preflight_catches_unprefixed_reusable_concurrency_group(tmp_path: Path) -> None:
    wf_dir = tmp_path / ".github" / "workflows"
    wf_dir.mkdir(parents=True)
    wf = wf_dir / "reusable-foo.yml"
    wf.write_text(
        "name: Foo\n"
        "concurrency:\n"
        "  group: ${{ github.workflow }}-${{ github.repository }}-${{ github.ref }}\n"
        "  cancel-in-progress: true\n",
        encoding="utf-8",
    )
    _init_git(tmp_path)
    ok, issues = release_fast_preflight.run_fast_preflight(tmp_path)
    assert not ok
    assert any("reusable-foo.yml" in msg and "prefix" in msg for msg in issues)

    wf.write_text(
        "name: Foo\n"
        "concurrency:\n"
        "  group: reusable-foo-${{ github.workflow }}-${{ github.repository }}-${{ github.ref }}\n"
        "  cancel-in-progress: true\n",
        encoding="utf-8",
    )
    ok_clean, issues_clean = release_fast_preflight.run_fast_preflight(tmp_path)
    assert ok_clean, issues_clean
