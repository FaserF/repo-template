#!/usr/bin/env python3
"""SessionStart hook injecting accurate self-host Docker & bind-mount topology."""

from __future__ import annotations

import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from host_topology import format_topology_banner  # noqa: E402


def main() -> int:
    try:
        sys.stdin.read()
    except OSError:
        pass
    msg = format_topology_banner()
    print(json.dumps({"injectSteps": [{"systemMessage": {"systemMessage": msg}}], "systemMessage": msg}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
