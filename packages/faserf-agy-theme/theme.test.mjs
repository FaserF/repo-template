import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { SEASONS, TIMES, WEATHERS, renderSceneSvgs } from "./scripts/scene-svg.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const pkgRoot = __dirname;

const RESERVED_DARK_LABELS = new Set([
  "Default", "Catppuccin", "Everforest", "Gruvbox Material", "Default Dark",
  "Legacy Dark", "Dracula", "Monokai", "Nord", "One Dark Pro",
  "Solarized Dark", "Tokyo Night", "Vesper",
]);

test("plugin.json contains only supported top-level fields", () => {
  const allowed = new Set([
    "name", "description", "logo", "suggestedPrompts", "displayName",
    "version", "author", "homepage", "repository", "disabled",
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
  assert.ok(!RESERVED_DARK_LABELS.has(theme.label));
  for (const surf of ["home", "chat", "chatColumn"]) {
    assert.ok(fs.existsSync(path.join(pkgRoot, theme.wallpapers[surf].src)));
  }
});

test("all 96 season x time x weather SVG scenes are safe, compact, animated, and accessible", () => {
  for (const season of SEASONS) {
    for (const time of TIMES) {
      for (const weather of WEATHERS) {
        const { homeSvg, chatSvg, chatColumnSvg } = renderSceneSvgs({ season, time, weather });
        for (const [name, content] of [["home.svg", homeSvg], ["chat.svg", chatSvg], ["chat-column.svg", chatColumnSvg]]) {
          const ctx = `${season}/${time}/${weather}/${name}`;
          assert.ok(Buffer.byteLength(content, "utf8") <= 512 * 1024, `${ctx} > 512 KiB`);
          assert.ok(content.includes('xmlns="http://www.w3.org/2000/svg"'), `${ctx} missing xmlns`);
          assert.ok(!/<script/i.test(content), `${ctx} contains <script>`);
          assert.ok(!/<!DOCTYPE/i.test(content), `${ctx} contains DTD`);
          assert.ok(!/https?:\/\//i.test(content.replace('http://www.w3.org/2000/svg', "")), `${ctx} external URL`);
          assert.ok(content.includes("@keyframes"), `${ctx} missing @keyframes`);
          assert.ok(content.includes("prefers-reduced-motion"), `${ctx} missing reduced-motion`);
        }
        assert.ok(homeSvg.includes("patrolWide"), `${season}/${time}/${weather} missing patrolWide`);
        assert.ok(homeSvg.includes("liftCube"), `${season}/${time}/${weather} missing liftCube`);
        assert.ok(homeSvg.includes("greetCycle"), `${season}/${time}/${weather} missing greetCycle`);
      }
    }
  }
  const en = renderSceneSvgs({ season: "summer", time: "dusk", weather: "clear" });
  assert.ok(en.homeSvg.includes("Good evening"), "missing EN default greeting");
  const de = renderSceneSvgs({ season: "winter", time: "day", weather: "rain", lang: "de" });
  assert.ok(de.homeSvg.includes("trocken &amp; im Flow"), "missing proper XML escaping for & in DE greeting");
});

test("cli/faserf-dark.json defines required CLI 1.6 color keys", () => {
  const cli = JSON.parse(fs.readFileSync(path.join(pkgRoot, "cli", "faserf-dark.json"), "utf8"));
  assert.equal(cli.name, "FaserF Dark");
  assert.equal(cli.colors.accent, "#3b5bdb");
  for (const k of ["background", "surface", "accent", "text", "muted", "border", "success", "warning", "error"]) {
    assert.match(cli.colors[k], /^#[0-9a-f]{6}$/i);
  }
});
