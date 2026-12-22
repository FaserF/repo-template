#!/usr/bin/env node
/**
 * FaserF v8 Design Token Generator
 * Single source of truth: frontend-template/shared-tokens/faserf-tokens.json
 *
 * Emits:
 *   - frontend-template/shared-tokens/faserf-tokens.css
 *   - frontend-template/shared-tokens/faserf-themes.css
 *   - frontend-template/shared-tokens/faserf_tokens.dart
 *   - frontend-template/shared-tokens/faserf_tokens.kt
 *   - frontend-template/ha-ui/tokens.css.ts
 */
import { buildTokenOutputs, loadTokenSource, writeTokenOutputs } from "./tokens/json.mjs";

const tokens = loadTokenSource();
const outputs = buildTokenOutputs(tokens);
writeTokenOutputs(outputs);
