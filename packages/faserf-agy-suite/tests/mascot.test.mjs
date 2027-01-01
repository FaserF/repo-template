import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { VALID_HATS, normalizeHat, renderHat } from "../scripts/mascot-hats.mjs";
import { VALID_PERCHES, renderLiveChatColumnSvg, resolvePerchCoords } from "../scripts/mascot-live-svg.mjs";
import { VALID_ACTS } from "../scripts/mascot-props.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const pkgRoot = path.resolve(__dirname, "..");

test("live mascot modules contain zero hardcoded #rrggbb palette literals", () => {
  for (const name of ["mascot-palette.mjs", "mascot-hats.mjs", "mascot-props.mjs", "mascot-live-svg.mjs"]) {
    const src = fs.readFileSync(path.join(pkgRoot, "scripts", name), "utf8");
    assert.doesNotMatch(src, /#[0-9a-fA-F]{6}\b/, `${name} must derive colors from @faserf/tokens`);
  }
});

test("all 25 activity states render safe, animated SVG with SMIL and reduced-motion", () => {
  assert.equal(VALID_ACTS.length, 25);
  for (const act of VALID_ACTS) {
    const svg = renderLiveChatColumnSvg({
      act,
      hat: "wizard_hat",
      perch: "auto",
      glintEyes: true,
      subagentCount: act === "swarm" ? 3 : 0,
      detail: `unit test <${act}> & safe`,
    });
    assert.ok(Buffer.byteLength(svg, "utf8") <= 512 * 1024, `${act} exceeds 512 KiB`);
    assert.ok(svg.includes('xmlns="http://www.w3.org/2000/svg"'), `${act} missing xmlns`);
    assert.ok(!/<script/i.test(svg), `${act} contains <script>`);
    assert.ok(!/<!DOCTYPE/i.test(svg), `${act} contains DTD`);
    assert.ok(!/https?:\/\//i.test(svg.replace("http://www.w3.org/2000/svg", "")), `${act} contains external URL`);
    assert.ok(svg.includes("@keyframes"), `${act} missing CSS @keyframes`);
    assert.ok(svg.includes("prefers-reduced-motion"), `${act} missing prefers-reduced-motion`);
    assert.ok(svg.includes(`data-act="${act}"`), `${act} missing data-act attribute`);
    assert.ok(svg.includes("&lt;") && svg.includes("&amp;"), `${act} failed XML escaping`);
    if (act !== "idle") {
      assert.ok(/<animate(Transform)?\b/.test(svg), `${act} missing SMIL animation`);
    }
  }
});

test("all 11 hats render cleanly and busy-agy aliases normalize", () => {
  assert.equal(VALID_HATS.length, 11);
  assert.equal(normalizeHat("wizard"), "wizard_hat");
  assert.equal(normalizeHat("pirate"), "pirate_bandana");
  assert.equal(normalizeHat("crown"), "royal_crown");
  assert.equal(normalizeHat("headphones"), "dj_headphones");
  assert.equal(normalizeHat("halo"), "halo_crown");
  assert.equal(normalizeHat("unknown_hat"), "seasonal_auto");

  const rendered = new Set();
  for (const hat of VALID_HATS) {
    const frag = renderHat(hat, { season: "winter", weather: "clear" });
    if (hat === "none") {
      assert.equal(frag, "");
    } else {
      assert.ok(frag.includes("data-hat="), `${hat} missing data-hat`);
      rendered.add(frag);
    }
  }
  assert.equal(rendered.size, VALID_HATS.length - 1, "each hat must produce distinct markup");
});

test("perch auto lifts above queue while working and stays at box when idle", () => {
  assert.deepEqual(VALID_PERCHES, ["auto", "box", "above-queue", "top-right"]);
  assert.equal(resolvePerchCoords("auto", "idle").resolved, "box");
  assert.equal(resolvePerchCoords("auto", "coding").resolved, "above-queue");
  assert.equal(resolvePerchCoords("auto", "done").resolved, "box");
  assert.equal(resolvePerchCoords("top-right", "idle").resolved, "top-right");
});

test("subagent mini-buddies render 1..5 orbs with paper airplane", () => {
  const two = renderLiveChatColumnSvg({ act: "coding", subagentCount: 2 });
  assert.ok(two.includes('data-buddies="2"'));
  assert.ok(two.includes("<polygon"));

  const five = renderLiveChatColumnSvg({ act: "swarm", subagentCount: 9 });
  assert.ok(five.includes('data-buddies="5"'), "subagentCount must clamp to 5");
});
