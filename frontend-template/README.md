# Shared Home Assistant Panel Shell Template

Canonical Mini-App UI shell for all `FaserF/ha-*` integrations with embedded `panel_custom` Web UIs:

- **`ha-panel-shell.ts`**: Lit/Vite TypeScript module (`ha-finance-hub`, `ha-issue-reporter`).
- **`ha-panel-shell.js`**: Zero-build ES module / pattern (`ha-gamesfree`, `ha-googlehome`).

## Features

1. **Sticky 56px HA-native Top Bar (`.ha-topbar`)** with `☰` Sidebar toggle (`hass-toggle-menu`) and `←` Back-to-HA navigation (`window.parent.history.back()` / `/` fallback) for mobile & Ingress.
2. **Full HA Theme Token Parity (Light & Dark)** using `--primary-background-color`, `--ha-card-background`, `--secondary-background-color`, `--primary-text-color`, `--secondary-text-color`, `--primary-color`, `--divider-color`, `--ha-card-border-radius`.
3. **Single-row horizontal scrollable tab strip (`.ha-nav-strip`)** and compact mobile-first content spacing.
