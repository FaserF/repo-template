---
title: Unified App Control & E2E Automation
sidebar:
  label: App Control & E2E
---

FaserF's unified app control architecture standardizes deterministic inspection, automation, and E2E testing across Desktop (Compose for Desktop) and Android (TV & Phone) applications.

## Architecture Overview

```mermaid
flowchart LR
    CLI["faserf-ctl\n(Python 3.14+ CLI & YAML Runner)"]
    DESK["DesktopTransport\n(127.0.0.1 HTTP + Bearer)"]
    ADB["AdbTransport\n(am broadcast + base64 JSON)"]
    CORE["de.faserf:app-control-core\n(Kotlin/JVM ControlDispatcher)"]
    APP["App ControlTarget\n(Routes, Settings, Actions, State, Logs)"]

    CLI --> DESK --> CORE
    CLI --> ADB --> CORE
    CORE --> APP
```

## Components

| Component | Location | Role |
| :--- | :--- | :--- |
| **`de.faserf:app-control-core`** | `android-packages/app-control-core/` | Pure Kotlin/JVM protocol codec, `ControlRegistry`, `ControlTarget`, and `ControlDispatcher` |
| **`faserf-ctl`** | `packages/faserf-ctl/` | Python 3.14+ CLI, Desktop HTTP & Android ADB transports, YAML E2E runner, JUnit XML, coverage analyzer |
| **`reusable-desktop-e2e.yml`** | `.github/workflows/reusable-desktop-e2e.yml` | Windows silent installer + `faserf-ctl` flows + uninstall check & Linux `xvfb-run` Compose UI tests |
| **`reusable-android-e2e.yml`** | `.github/workflows/reusable-android-e2e.yml` | Uniform containerized Virtual Android (`redroid/redroid:15.0.0_64only-latest`) + `faserf-ctl` / Maestro / crash scan |

## Detailed References

- [Protocol, Kotlin Core & CLI Reference](references/app-control-protocol.md) — JSON envelope, 16 dispatcher commands, `ControlTarget` interface, and `faserf-ctl` YAML flow schema
- [Reusable Desktop & Android E2E CI Reference](references/app-control-ci.md) — workflow inputs, Windows/Linux jobs, unified Redroid Virtual Android container, and coverage gates
