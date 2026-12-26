"""Unit tests for packages/faserf-agy-suite memory hooks, distiller, and redaction."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS_DIR = ROOT / "packages" / "faserf-agy-suite" / "scripts"
sys.path.insert(0, str(SCRIPTS_DIR))

from distiller import (  # noqa: E402
    chunk_markdown_artifact,
    distill_conversation_dir,
    parse_transcript_turns,
)
from hook_pre_invocation import (  # noqa: E402
    _TRIVIAL_RE,
    _detect_offload_hint,
    _extract_prompt,
)
from vector_client import VectorConfig, make_chunk_id, redact_secrets  # noqa: E402


def _make_cfg(**overrides: object) -> VectorConfig:
    base: dict[str, object] = {
        "query_enabled": True,
        "sync_enabled": True,
        "learn_lessons": True,
        "pg_dsn": "",
        "pg_host": "",
        "pg_port": 5432,
        "pg_user": "mcphub",
        "pg_password": "",
        "pg_database": "hermes_memory",
        "embed_url": "",
        "node_name": "test-node",
        "omniroute_url": "",
        "omniroute_api_key": "",
    }
    base.update(overrides)
    return VectorConfig(**base)  # type: ignore[arg-type]


def test_redact_secrets_masks_tokens_and_passwords() -> None:
    raw = (
        "OPENAI=sk-proj-1234567890abcdef token=mcphub_secretvalue12345 "
        "password=supersecretpass Bearer abcdefghijklmnopqrstuvwx "
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U"
    )
    cleaned = redact_secrets(raw)
    assert "1234567890abcdef" not in cleaned
    assert "secretvalue12345" not in cleaned
    assert "supersecretpass" not in cleaned
    assert "abcdefghijklmnopqrstuvwx" not in cleaned
    assert "dozjgNryP4J3jVmNHl0w5N" not in cleaned
    assert "[REDACTED_SECRET]" in cleaned
    assert "[REDACTED_JWT]" in cleaned


def test_trivial_prompt_and_offload_hint() -> None:
    assert _TRIVIAL_RE.match("ok")
    assert _TRIVIAL_RE.match("/status light.desk")
    assert _TRIVIAL_RE.match("/toggle switch.tv")
    assert _TRIVIAL_RE.match("git status")
    assert not _TRIVIAL_RE.match(
        "Wie haben wir das Jellyfin Streaming Problem im Launcher gelöst?"
    )
    assert (
        _extract_prompt({"lastUserInput": "<USER_REQUEST>hello</USER_REQUEST>"})
        == "hello"
    )
    assert _detect_offload_hint("short log") == ""
    assert "OmniRoute" in _detect_offload_hint(
        "Please summarize this long traceback log from the backend service right now"
    )
    assert "AGX" in _detect_offload_hint(
        "Please design the architecture and evaluate trade-offs for our module"
    )


def test_distiller_skips_subagents_and_extracts_artifacts(tmp_path: Path) -> None:
    sub_dir = tmp_path / "sub-1"
    (sub_dir / ".system_generated" / "logs").mkdir(parents=True)
    (sub_dir / ".system_generated" / "logs" / "transcript.jsonl").write_text(
        json.dumps({"type": "PLANNER_RESPONSE", "content": "Subagent finished."})
        + "\n",
        encoding="utf-8",
    )
    is_user, chunks = distill_conversation_dir(sub_dir, _make_cfg())
    assert not is_user
    assert chunks == []

    user_dir = tmp_path / "user-1"
    (user_dir / ".system_generated" / "logs").mkdir(parents=True)
    lines = [
        {
            "type": "USER_INPUT",
            "source": "USER_EXPLICIT",
            "created_at": "2026-12-24T12:00:00Z",
            "content": "<USER_REQUEST>Fix the pgvector timeout bug in worker node</USER_REQUEST>",
        },
        {
            "type": "PLANNER_RESPONSE",
            "content": "Root cause was a missing tailscale serve TCP forwarding rule on the embedding port. Fixed by exposing the port tailnet-only.",
            "tool_calls": [{"name": "edit_file", "args": {"Path": "/app/client.py"}}],
        },
    ]
    (user_dir / ".system_generated" / "logs" / "transcript.jsonl").write_text(
        "\n".join(json.dumps(x) for x in lines) + "\n",
        encoding="utf-8",
    )
    (user_dir / "walkthrough.md").write_text(
        "# Walkthrough\n\nImplemented opt-in pgvector continuous learning and verified hooks end to end.\n",
        encoding="utf-8",
    )

    parsed_ok, turns = parse_transcript_turns(
        user_dir / ".system_generated" / "logs" / "transcript.jsonl"
    )
    assert parsed_ok and len(turns) == 1
    assert "/app/client.py" in turns[0]["files"]

    art_chunks = chunk_markdown_artifact("user-1", user_dir / "walkthrough.md")
    assert len(art_chunks) == 1

    is_user, all_chunks = distill_conversation_dir(user_dir, _make_cfg())
    assert is_user
    stypes = {c["source_type"] for c in all_chunks}
    assert {"agy_chat", "agy_artifact", "agy_lesson"}.issubset(stypes)


def test_hooks_fail_open_with_valid_protojson(tmp_path: Path) -> None:
    env = {
        "PATH": "/usr/bin:/bin",
        "HOME": str(tmp_path),
        "USERPROFILE": str(tmp_path),
        "AGY_VECTOR_QUERY_ENABLED": "true",
        "AGY_VECTOR_SYNC_ENABLED": "false",
    }
    pre = subprocess.run(
        [sys.executable, str(SCRIPTS_DIR / "hook_pre_invocation.py")],
        input=json.dumps(
            {
                "invocationNum": 0,
                "conversationId": "c1",
                "lastUserInput": "Explain pgvector index setup",
                "artifactDirectoryPath": str(tmp_path),
            }
        ),
        text=True,
        capture_output=True,
        env=env,
        check=True,
    )
    pre_out = json.loads(pre.stdout)
    assert isinstance(pre_out, dict)
    assert pre_out.get("terminationBehavior") == ""

    nudge = subprocess.run(
        [sys.executable, str(SCRIPTS_DIR / "hook_pre_tool_nudge.py")],
        input=json.dumps(
            {"conversationId": "c1", "toolCall": {"name": "read_file", "args": {}}}
        ),
        text=True,
        capture_output=True,
        env=env,
        check=True,
    )
    assert json.loads(nudge.stdout)["decision"] == "allow"

    stop = subprocess.run(
        [sys.executable, str(SCRIPTS_DIR / "hook_stop_sync.py")],
        input=json.dumps({"conversationId": "c1", "terminationReason": "NO_TOOL_CALL"}),
        text=True,
        capture_output=True,
        env=env,
        check=True,
    )
    assert json.loads(stop.stdout)["decision"] == "allow"


def test_make_chunk_id_deterministic() -> None:
    assert make_chunk_id("agy_chat", "abc") == make_chunk_id("agy_chat", "abc")
    assert make_chunk_id("agy_chat", "abc") != make_chunk_id("agy_chat", "xyz")
