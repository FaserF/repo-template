# faserf-ctl

Unified CLI, YAML E2E flow runner, and manifest coverage checker for FaserF `app-control-core` targets (Desktop loopback HTTP and Android ADB broadcast).

## Installation

```bash
pip install -e packages/faserf-ctl
```

## Quick Usage

```bash
# Direct protocol commands (Desktop HTTP)
faserf-ctl --target desktop ping
faserf-ctl --target desktop navigate settings --sub theme
faserf-ctl --target desktop settings set theme.mode oled

# Direct protocol commands (Android ADB)
faserf-ctl --target adb --serial 127.0.0.1:5555 ping

# Run YAML E2E flows with JUnit report
faserf-ctl run e2e/flows/common e2e/flows/desktop --target desktop --out .e2e-out --junit .e2e-out/junit.xml

# Check flow coverage against exported app control manifest
faserf-ctl coverage --manifest control-manifest.json --flows e2e/flows/ --report .e2e-out/coverage.md
```
