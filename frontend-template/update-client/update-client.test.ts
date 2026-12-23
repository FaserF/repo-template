import fs from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import {
  compareVersions,
  formatVersionBadge,
  isMutableTag,
  normalizeVersion,
  renderMarkdown,
  selectCandidate,
} from "./src/index";

const CONF_DIR = path.resolve(__dirname, "../../shared/ecosystem/update-conformance");
const loadJson = (name: string) =>
  JSON.parse(fs.readFileSync(path.join(CONF_DIR, name), "utf-8").replace(/^\uFEFF/, ""));

describe("@faserf/update-client conformance", () => {
  it("passes version_compare.json", () => {
    const data = loadJson("version_compare.json");
    for (const tag of data.mutable_tags) {
      expect(isMutableTag(tag), tag).toBe(true);
    }
    for (const c of data.normalize_cases) {
      expect(normalizeVersion(c.input), c.input).toBe(c.expected);
    }
    for (const c of data.compare_cases) {
      expect(
        compareVersions(c.a, c.b, { aPublished: c.a_published, bPublished: c.b_published }),
        `${c.a} vs ${c.b}`,
      ).toBe(c.expected);
    }
    expect(formatVersionBadge("v1.2.3")).toBe("v1.2.3");
    expect(formatVersionBadge("1.2.3")).toBe("v1.2.3");
  });

  it("passes channel_select.json", () => {
    const data = loadJson("channel_select.json");
    for (const c of data.cases) {
      const res = selectCandidate(data.releases, {
        channel: c.channel,
        installedVersion: c.installed,
        requireAsset: c.require_asset,
        skipVersion: c.skip_version,
      });
      expect(res.target?.tag_name ?? null, c.name).toBe(c.expected_tag);
      if ("expected_skipped" in c) {
        expect(res.skippedVersion, c.name).toBe(c.expected_skipped);
      }
    }
  });

  it("renders sanitized GFM markdown with auto-links", () => {
    const html = renderMarkdown("Fixed #42 by @FaserF <script>alert(1)</script>", {
      githubRepo: "FaserF/repo-template",
    });
    expect(html).not.toContain("<script");
    expect(html).toContain("/issues/42");
    expect(html).toContain("https://github.com/FaserF");
  });
});
