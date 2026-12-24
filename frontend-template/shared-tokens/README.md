# @faserf/tokens v10.0.0

Single source of truth for FaserF design tokens across Web, Home Assistant panels, Flutter, and Jetpack Compose.

## Source & Generation

- Edit only [`faserf-tokens.json`](./faserf-tokens.json) (W3C DTCG format).
- Regenerate all artifacts:

```bash
node scripts/generate_tokens.mjs
```

- Run contrast and contract tests:

```bash
node --test frontend-template/shared-tokens/tokens.test.ts
```

## Outputs

- `faserf-tokens.css` — `@layer faserf.tokens`, OKLCH + `light-dark()`, `--faserf-accent-50..950` ramp, `@property` registrations, clean 3-tier surface hierarchy.
- `faserf-themes.css` — `data-faserf-theme="auto|light|dark"`, `data-faserf-oled`, `data-faserf-eco` (6 presets), `data-faserf-brand` (5 presets), self-hosted variable fonts, `forced-colors` & `prefers-contrast` modes.
- `faserf-base.css` — `@layer faserf.base`, reset, `:focus-visible`, `100dvh`, safe-area helpers, `--faserf-tap-min` utility, `tabular-nums` KPI/table rules, reduced-motion blur disabling.
- `faserf_tokens.dart` — Flutter `Color` constants, `FaserfEcoAccents`, and `FaserfThemeData.build()`.
- `../../android-packages/compose-designsystem/src/main/kotlin/de/faserf/designsystem/tokens/FaserfColorTokens.kt` — Jetpack Compose `Color`, `Motion`, `Glass`, and `Tv` token objects.
- `../ha-ui/tokens.css.ts` — Lit `haUiTokens` without hardcoded hex fallbacks.

## v4 → v5 Migration Table

| v4 Token / Attribute | v5 Replacement | Notes |
| --- | --- | --- |
| `--faserf-surface-1` | `--faserf-bg` | Deprecated alias kept in v5 |
| `--faserf-surface-2` | `--faserf-surface` | Deprecated alias kept in v5 |
| `--faserf-surface-elevated` | `--faserf-surface-2` | Deprecated alias kept in v5 |
| `--faserf-text-primary` | `--faserf-text` | Deprecated alias kept in v5 |
| `--faserf-text-secondary` | `--faserf-text-muted` | Deprecated alias kept in v5 |
| `--faserf-hairline` | `--faserf-border` | Deprecated alias kept in v5 |
| `--faserf-hairline-strong` | `--faserf-border-strong` | Deprecated alias kept in v5 |
| `--faserf-accent-dark` | `--faserf-accent-active` | Deprecated alias kept in v5 |
| `--faserf-accent-light` | `--faserf-accent-hover` | Deprecated alias kept in v5 |
| `--faserf-accent-alpha` | `--faserf-accent-soft` | Deprecated alias kept in v5 |
| `--faserf-radius-pill` | `--faserf-radius-full` | Deprecated alias kept in v5 |
| `--faserf-shadow-soft` | `--faserf-shadow-2` | Deprecated alias kept in v5 |
| `--faserf-shadow-float` | `--faserf-shadow-3` | Deprecated alias kept in v5 |
| `--faserf-spring` | `--faserf-ease-emphasized` | Deprecated alias kept in v5 |
| `--faserf-gain` / `--faserf-loss` | `--faserf-ok` / `--faserf-err` | Deprecated alias kept in v5 |
| `data-faserf-theme="glass"` | `data-faserf-theme="dark"` | Legacy selector mapped |
| `data-faserf-theme="minimal"` | `data-faserf-theme="light"` | Legacy selector mapped |
| `data-faserf-theme="oled"` | `data-faserf-theme="dark" data-faserf-oled` | Legacy selector mapped |
| `data-theme="dark\|light\|oled"` | `data-faserf-theme="dark\|light"` (+ `data-faserf-oled`) | Legacy selector mapped |
| `Inter` font fallback | Self-hosted `IBM Plex Sans Variable` | Zero external font requests |
