#!/usr/bin/env node
/**
 * FaserF v10 Design Token Generator
 * Single source of truth: frontend-template/shared-tokens/faserf-tokens.json
 *
 * Emits:
 *   - frontend-template/shared-tokens/faserf-tokens.css
 *   - frontend-template/shared-tokens/faserf-themes.css
 *   - frontend-template/shared-tokens/faserf_tokens.dart
 *   - frontend-template/ha-ui/tokens.css.ts
 *   - android-packages/compose-designsystem/.../tokens/Faserf{Color,Motion,Glass,Tv}Tokens.kt
 */
import { buildTokenOutputs, loadTokenSource, writeTokenOutputs } from "./tokens/json.mjs";

const tokens = loadTokenSource();
const outputs = buildTokenOutputs(tokens);
writeTokenOutputs(outputs);
