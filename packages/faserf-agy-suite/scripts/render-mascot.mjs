#!/usr/bin/env node
/**
 * Thin CLI renderer for live Cyber-Orb chatColumn SVGs.
 * Invoked by Python mascot_wallpaper.py only on SHA-1 cache misses.
 *
 * Usage:
 *   echo '{"act":"coding","hat":"wizard_hat"}' | node render-mascot.mjs [--out file.svg]
 */
import fs from "node:fs";
import path from "node:path";
import { renderLiveChatColumnSvg } from "./mascot-live-svg.mjs";

const args = process.argv.slice(2);
const outIdx = args.indexOf("--out");
const outPath = outIdx >= 0 ? args[outIdx + 1] : "";
const jsonIdx = args.indexOf("--json");

let raw = jsonIdx >= 0 ? args[jsonIdx + 1] || "{}" : "";
if (!raw) {
  raw = fs.readFileSync(0, "utf8");
}
const state = raw.trim() ? JSON.parse(raw) : {};
const svg = renderLiveChatColumnSvg(state);

if (outPath) {
  fs.mkdirSync(path.dirname(path.resolve(outPath)), { recursive: true });
  fs.writeFileSync(outPath, svg, "utf8");
} else {
  process.stdout.write(svg);
}
