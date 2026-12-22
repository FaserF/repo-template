import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const pkgRoot = __dirname;

const RESERVED_DARK_LABELS = new Set([
  "Default",
  "Catppuccin",
  "Everforest",
  "Gruvbox Material",
  "Default Dark",
  "Legacy Dark",
  "Dracula",
  "Monokai",
  "Nord",
  "One Dark Pro",
  "Solarized Dark",
  "Tokyo Night",
  "Vesper",
]);

test("plugin.json contains only supported top-level fields", () => {
  const allowed = new Set([
    "name",
    "description",
    "logo",
    "suggestedPrompts",
    "displayName",
    "version",
    "author",
    "homepage",
    "repository",
    "disabled",
  ]);
  const manifest = JSON.parse(fs.readFileSync(path.join(pkgRoot, "plugin.json"), "utf8"));
  for (const key of Object.keys(manifest)) {
    assert.ok(allowed.has(key), `Unexpected field in plugin.json: ${key}`);
  }
  assert.equal(manifest.name, "faserf-agy-theme");
  assert.ok(fs.existsSync(path.join(pkgRoot, manifest.logo)));
});

test("themes/faserf-dark.json satisfies AGY theme schema & deeper cobalt palette", () => {
  const raw = fs.readFileSync(path.join(pkgRoot, "themes", "faserf-dark.json"), "utf8");
  assert.ok(Buffer.byteLength(raw, "utf8") <= 64 * 1024, "theme exceeds 64 KiB limit");
  const theme = JSON.parse(raw);
  assert.equal(theme.mode, "dark");
  assert.equal(theme.seeds.primary, "#3b5bdb");
  assert.equal(theme.seeds.primaryForeground, "#f8fafc");
  assert.ok(!RESERVED_DARK_LABELS.has(theme.label), `label collides with built-in: ${theme.label}`);

  for (const coreKey of ["background", "foreground", "primary", "primaryForeground", "codeForeground"]) {
    assert.match(theme.seeds[coreKey], /^#[0-9a-f]{6}$/i, `core seed ${coreKey} must be opaque #rrggbb`);
  }
  for (const surf of ["home", "chat", "chatColumn"]) {
    const wp = theme.wallpapers[surf];
    assert.ok(wp?.src, `missing wallpaper ${surf}`);
    const full = path.join(pkgRoot, wp.src);
    assert.ok(fs.existsSync(full), `missing asset ${wp.src}`);
  }
});

test("SVG assets are safe, compact, animated, and respect prefers-reduced-motion", () => {
  for (const name of ["home.svg", "chat.svg", "chat-column.svg"]) {
    const content = fs.readFileSync(path.join(pkgRoot, "assets", name), "utf8");
    assert.ok(Buffer.byteLength(content, "utf8") <= 512 * 1024, `${name} exceeds 512 KiB`);
    assert.ok(content.includes('xmlns="http://www.w3.org/2000/svg"'), `${name} missing svg xmlns`);
    assert.ok(!/<script/i.test(content), `${name} must not contain <script>`);
    assert.ok(!/<!DOCTYPE/i.test(content), `${name} must not contain DTD`);
    assert.ok(!/https?:\/\//i.test(content.replace('http://www.w3.org/2000/svg', "")), `${name} must not reference external URLs`);
    assert.ok(content.includes("@keyframes"), `${name} missing CSS @keyframes animation`);
    assert.ok(content.includes("prefers-reduced-motion"), `${name} must honor prefers-reduced-motion`);
  }
});

test("cli/faserf-dark.json defines required CLI 1.6 color keys", () => {
  const cli = JSON.parse(fs.readFileSync(path.join(pkgRoot, "cli", "faserf-dark.json"), "utf8"));
  assert.equal(cli.name, "FaserF Dark");
  assert.equal(cli.type, "dark");
  assert.equal(cli.colors.accent, "#3b5bdb");
  for (const k of ["background", "surface", "accent", "text", "muted", "border", "success", "warning", "error"]) {
    assert.match(cli.colors[k], /^#[0-9a-f]{6}$/i);
  }
});
