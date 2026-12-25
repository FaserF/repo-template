import { describe, expect, it, vi } from "vitest";
import { FaserfGithubLinks, fetchInstalledVersionChangelog } from "./src/github-links";

describe("FaserfGithubLinks", () => {
  it("builds canonical GitHub URLs and verifies trusted asset URLs", () => {
    expect(FaserfGithubLinks.repoUrl("FaserF/repo-template")).toBe(
      "https://github.com/FaserF/repo-template",
    );
    expect(FaserfGithubLinks.latestReleaseApiUrl("FaserF/repo-template")).toBe(
      "https://api.github.com/repos/FaserF/repo-template/releases/latest",
    );
    expect(FaserfGithubLinks.repoIdLatestReleaseApiUrl(99)).toBe(
      "https://api.github.com/repositories/99/releases/latest",
    );
    expect(FaserfGithubLinks.atomFeedUrl("FaserF/repo-template")).toBe(
      "https://github.com/FaserF/repo-template/releases.atom",
    );
    expect(
      FaserfGithubLinks.verifyTrustedAssetUrl(
        "https://github.com/FaserF/repo-template/releases/download/v1.0.0/app.apk",
        "FaserF/repo-template",
      ),
    ).toBe(true);
    expect(
      FaserfGithubLinks.verifyTrustedAssetUrl(
        "https://github.com/Other/repo-template/releases/download/v1.0.0/app.apk",
        "FaserF/repo-template",
      ),
    ).toBe(false);
    expect(
      FaserfGithubLinks.verifyTrustedAssetUrl(
        "http://github.com/FaserF/repo-template/releases/download/v1.0.0/app.apk",
        "FaserF/repo-template",
      ),
    ).toBe(false);
  });

  it("falls back from API 429 to Atom + raw CHANGELOG.md", async () => {
    const mockFetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/releases?per_page=")) {
        return new Response("rate limited", { status: 429 });
      }
      if (url.endsWith("/releases.atom")) {
        return new Response(
          `<feed><entry><title>v2.1.0</title><updated>2026-12-20T10:00:00Z</updated><link href="https://github.com/FaserF/example/releases/tag/v2.1.0"/></entry></feed>`,
          { status: 200 },
        );
      }
      if (url.endsWith("/CHANGELOG.md")) {
        return new Response("## [2.1.0] - 2026-12-20\n- Calming soundscape engine", { status: 200 });
      }
      return new Response("", { status: 404 });
    });

    const result = await fetchInstalledVersionChangelog("FaserF/example", "2.1.0", {
      fetchImpl: mockFetch as unknown as typeof fetch,
    });
    expect(result.source).toBe("atom");
    expect(result.releaseDate).toBe("2026-12-20");
    expect(result.markdown).toContain("Calming soundscape engine");
  });

  it("falls back to bundled markdown when offline", async () => {
    const mockFetch = vi.fn(async () => new Response("", { status: 503 }));
    const result = await fetchInstalledVersionChangelog("FaserF/example", "1.0.0", {
      fetchImpl: mockFetch as unknown as typeof fetch,
      bundledChangelogMarkdown: "## [1.0.0] - 2026-09-01\n- Offline notes",
    });
    expect(result.source).toBe("cache");
    expect(result.releaseDate).toBe("2026-09-01");
    expect(result.markdown).toContain("Offline notes");
  });
});
