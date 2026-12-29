"""Unit tests for recursive pip-audit and npm-audit checks in strict_security_scanner."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))

import strict_security_scanner as sss  # noqa: E402


def test_check_pip_audit_recursive(tmp_path: Path, monkeypatch) -> None:
    nested = tmp_path / "svc"
    nested.mkdir()
    (nested / "requirements.txt").write_text("demo==1.0.0\n", encoding="utf-8")
    ignored = tmp_path / "node_modules"
    ignored.mkdir()
    (ignored / "requirements.txt").write_text("ignored==0.1\n", encoding="utf-8")

    calls: list[str] = []

    def fake_run(cmd, **_kw):
        calls.append(str(cmd[2]))
        payload = {"dependencies": [{"name": "demo", "version": "1.0.0", "vulns": [{"id": "CVE-2026-1", "description": "boom"}]}]}
        return subprocess.CompletedProcess(cmd, 1, json.dumps(payload), "")

    monkeypatch.setattr(sss.shutil, "which", lambda n: "/usr/bin/pip-audit" if n == "pip-audit" else None)
    monkeypatch.setattr(sss.subprocess, "run", fake_run)

    findings = sss.check_pip_audit(tmp_path)
    assert len(calls) == 1 and calls[0].endswith("svc/requirements.txt")
    assert len(findings) == 1
    assert findings[0]["file"] == "svc/requirements.txt"
    assert findings[0]["id"] == "CVE-2026-1"


def test_check_npm_audit_recursive_high_only(tmp_path: Path, monkeypatch) -> None:
    web = tmp_path / "web"
    web.mkdir()
    (web / "package-lock.json").write_text("{}", encoding="utf-8")

    def fake_run(cmd, **kw):
        assert cmd == ["/usr/bin/npm", "audit", "--omit=dev", "--json", "--audit-level=high"]
        assert Path(kw["cwd"]) == web
        payload = {
            "vulnerabilities": {
                "bad-high": {"severity": "high"},
                "bad-crit": {"severity": "critical"},
                "skip-mod": {"severity": "moderate"},
            }
        }
        return subprocess.CompletedProcess(cmd, 1, json.dumps(payload), "")

    monkeypatch.setattr(sss.shutil, "which", lambda n: "/usr/bin/npm" if n == "npm" else None)
    monkeypatch.setattr(sss.subprocess, "run", fake_run)

    findings = sss.check_npm_audit(tmp_path)
    assert {f["module"] for f in findings} == {"bad-high", "bad-crit"}
    assert all(f["file"] == "web/package-lock.json" for f in findings)


def test_check_ast_hardening_eval_scope(tmp_path: Path) -> None:
    sample = tmp_path / "sample.py"
    sample.write_text(
        "import builtins\n"
        "def f(ctx, model):\n"
        "    ctx.eval('1+1')\n"
        "    model.eval()\n"
        "    eval('1+1')\n"
        "    builtins.eval('1+1')\n"
        "    exec('pass')\n"
        "    builtins.exec('pass')\n",
        encoding="utf-8",
    )
    findings = sss.check_ast_hardening(tmp_path)
    lines = sorted(f["line"] for f in findings)
    assert lines == [5, 6, 7, 8]
    assert all("Disallowed dynamic call:" in f["message"] for f in findings)
