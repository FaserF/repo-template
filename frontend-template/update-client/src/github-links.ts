import type { ReleaseInfo, UpdateSource } from "./types";
import { normalizeVersion } from "./version";

export const DEFAULT_GITHUB_WEB_BASE_URL = "https://github.com";
export const DEFAULT_GITHUB_API_BASE_URL = "https://api.github.com";
export const DEFAULT_GITHUB_RAW_BASE_URL = "https://raw.githubusercontent.com";

const OWNER_REPO_RE = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;
const TRUSTED_ASSET_HOSTS = new Set([
  "github.com",
  "api.github.com",
  "raw.githubusercontent.com",
  "objects.githubusercontent.com",
  "release-assets.githubusercontent.com",
  "codeload.github.com",
]);
const ISO_DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

export function normalizeOwnerRepo(ownerRepo: string): string {
  const clean = ownerRepo.trim().replace(/^\/+|\/+$/g, "");
  if (!OWNER_REPO_RE.test(clean)) {
    throw new Error(`Invalid GitHub owner/repo: '${ownerRepo}'`);
  }
  return clean;
}

export const FaserfGithubLinks = {
  repoUrl(ownerRepo: string, webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL): string {
    return `${webBaseUrl.replace(/\/+$/, "")}/${normalizeOwnerRepo(ownerRepo)}`;
  },
  docsUrl(
    ownerRepo: string,
    path = "",
    defaultBranch = "main",
    webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL,
  ): string {
    const repo = FaserfGithubLinks.repoUrl(ownerRepo, webBaseUrl);
    const cleanPath = path.trim().replace(/^\/+/, "");
    return cleanPath ? `${repo}/blob/${defaultBranch.replace(/^\/+|\/+$/g, "")}/${cleanPath}` : `${repo}#readme`;
  },
  releasesUrl(ownerRepo: string, webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL): string {
    return `${FaserfGithubLinks.repoUrl(ownerRepo, webBaseUrl)}/releases`;
  },
  latestReleaseWebUrl(ownerRepo: string, webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL): string {
    return `${FaserfGithubLinks.releasesUrl(ownerRepo, webBaseUrl)}/latest`;
  },
  resolvePreferredAndroidApkAsset(
    releaseJson: { assets?: Array<{ name?: string; browser_download_url?: string }> } | null | undefined,
    ownerRepo: string,
    webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL,
  ): string {
    const fallback = FaserfGithubLinks.latestReleaseWebUrl(ownerRepo, webBaseUrl);
    const assets = releaseJson?.assets;
    if (!Array.isArray(assets)) return fallback;
    let bestUrl = "";
    let bestScore = -1;
    for (const asset of assets) {
      const name = String(asset?.name ?? "").toLowerCase();
      const url = String(asset?.browser_download_url ?? "").trim();
      if (!name.endsWith(".apk") || !url) continue;
      if (!FaserfGithubLinks.verifyTrustedAssetUrl(url, ownerRepo)) continue;
      const score = name.includes("universal")
        ? 3
        : name.includes("arm64")
          ? 2
          : name.includes("standard") || name.includes("release")
            ? 1
            : 0;
      if (score > bestScore) {
        bestScore = score;
        bestUrl = url;
      }
    }
    return bestUrl || fallback;
  },
  releaseTagUrl(ownerRepo: string, tag: string, webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL): string {
    return `${FaserfGithubLinks.releasesUrl(ownerRepo, webBaseUrl)}/tag/${tag.trim()}`;
  },
  latestReleaseApiUrl(ownerRepo: string, apiBaseUrl = DEFAULT_GITHUB_API_BASE_URL): string {
    return `${apiBaseUrl.replace(/\/+$/, "")}/repos/${normalizeOwnerRepo(ownerRepo)}/releases/latest`;
  },
  repoIdLatestReleaseApiUrl(repoId: number, apiBaseUrl = DEFAULT_GITHUB_API_BASE_URL): string {
    if (!Number.isInteger(repoId) || repoId <= 0) {
      throw new Error(`GitHub repoId must be a positive integer: ${repoId}`);
    }
    return `${apiBaseUrl.replace(/\/+$/, "")}/repositories/${repoId}/releases/latest`;
  },
  releasesApiUrl(ownerRepo: string, perPage = 30, apiBaseUrl = DEFAULT_GITHUB_API_BASE_URL): string {
    const clamped = Math.max(1, Math.min(100, Math.floor(perPage)));
    return `${apiBaseUrl.replace(/\/+$/, "")}/repos/${normalizeOwnerRepo(ownerRepo)}/releases?per_page=${clamped}`;
  },
  atomFeedUrl(ownerRepo: string, webBaseUrl = DEFAULT_GITHUB_WEB_BASE_URL): string {
    return `${FaserfGithubLinks.repoUrl(ownerRepo, webBaseUrl)}/releases.atom`;
  },
  rawFileUrl(
    ownerRepo: string,
    path: string,
    branch = "main",
    rawBaseUrl = DEFAULT_GITHUB_RAW_BASE_URL,
  ): string {
    const cleanPath = path.trim().replace(/^\/+/, "");
    if (!cleanPath || cleanPath.includes("..")) {
      throw new Error(`Invalid raw file path: '${path}'`);
    }
    return `${rawBaseUrl.replace(/\/+$/, "")}/${normalizeOwnerRepo(ownerRepo)}/${branch.replace(/^\/+|\/+$/g, "")}/${cleanPath}`;
  },
  pluginManifestUrl(
    ownerRepo: string,
    path = "manifest.json",
    branch = "main",
    rawBaseUrl = DEFAULT_GITHUB_RAW_BASE_URL,
  ): string {
    return FaserfGithubLinks.rawFileUrl(ownerRepo, path, branch, rawBaseUrl);
  },
  verifyTrustedAssetUrl(url: string, expectedOwnerRepo: string): boolean {
    let expected: string;
    try {
      expected = normalizeOwnerRepo(expectedOwnerRepo).toLowerCase();
    } catch {
      return false;
    }
    let parsed: URL;
    try {
      parsed = new URL(url.trim());
    } catch {
      return false;
    }
    if (parsed.protocol !== "https:") return false;
    if (parsed.username || parsed.password) return false;
    const host = parsed.hostname.toLowerCase();
    if (!TRUSTED_ASSET_HOSTS.has(host)) return false;
    const path = parsed.pathname.toLowerCase();
    if (path.includes("..")) return false;
    if (host === "github.com" || host === "raw.githubusercontent.com" || host === "codeload.github.com") {
      return path.startsWith(`/${expected}/`);
    }
    if (host === "api.github.com") {
      return path.startsWith(`/repos/${expected}/`) || path.startsWith("/repositories/");
    }
    return true;
  },
};

export interface InstalledVersionChangelog {
  versionName: string;
  releaseDate: string | null;
  markdown: string;
  source: UpdateSource;
  releaseUrl: string;
}

export interface FetchChangelogOptions {
  bundledChangelogMarkdown?: string;
  defaultBranch?: string;
  fetchImpl?: typeof fetch;
  apiBaseUrl?: string;
  webBaseUrl?: string;
  rawBaseUrl?: string;
}

function versionsMatch(candidate: string, targetNorm: string): boolean {
  const norm = normalizeVersion(candidate) || candidate.trim().replace(/^v/i, "");
  return norm.toLowerCase() === targetNorm.toLowerCase();
}

function extractIsoDate(value?: string): string | null {
  const head = (value ?? "").slice(0, 10);
  return ISO_DATE_RE.test(head) ? head : null;
}

function parseAtomEntry(xml: string, targetNorm: string): { date: string | null; url: string | null; title: string } | null {
  const entryRe = /<entry>([\s\S]*?)<\/entry>/g;
  for (const match of xml.matchAll(entryRe)) {
    const block = match[1];
    const href = block.match(/<link[^>]*href="([^"]+)"/)?.[1] ?? "";
    const tag = href.match(/\/releases\/tag\/([^"/?#]+)/)?.[1] ?? "";
    if (!tag || !versionsMatch(tag, targetNorm)) continue;
    const title = block.match(/<title>([^<]*)<\/title>/)?.[1] ?? tag;
    const updated = block.match(/<updated>([^<]*)<\/updated>/)?.[1] ?? "";
    return { date: extractIsoDate(updated), url: href || null, title };
  }
  return null;
}

function extractMarkdownSection(md: string, targetNorm: string): { date: string | null; body: string } | null {
  const headingRe = /^#{1,3}\s+(?:\[v?([0-9][0-9A-Za-z._-]*)\](?:\([^)]*\))?|v?([0-9][0-9A-Za-z._-]*))(?:\s*(?:\((\d{4}-\d{2}-\d{2})\)|[-–—]\s*(\d{4}-\d{2}-\d{2})))?.*$/gm;
  const matches = [...md.matchAll(headingRe)];
  for (let i = 0; i < matches.length; i++) {
    const m = matches[i];
    const ver = m[1] || m[2] || "";
    if (!versionsMatch(ver, targetNorm)) continue;
    const start = (m.index ?? 0) + m[0].length;
    const end = i + 1 < matches.length ? (matches[i + 1].index ?? md.length) : md.length;
    return { date: m[3] || m[4] || null, body: md.slice(start, end).trim() };
  }
  return null;
}

/**
 * Fetches release notes + release date for the currently installed version using
 * fallback order: GitHub Releases API -> Atom feed -> raw `CHANGELOG.md` -> bundled markdown.
 */
export async function fetchInstalledVersionChangelog(
  ownerRepo: string,
  versionName: string,
  opts: FetchChangelogOptions = {},
): Promise<InstalledVersionChangelog> {
  const repo = normalizeOwnerRepo(ownerRepo);
  const branch = opts.defaultBranch ?? "main";
  const doFetch = opts.fetchImpl ?? fetch;
  const apiBase = opts.apiBaseUrl ?? DEFAULT_GITHUB_API_BASE_URL;
  const webBase = opts.webBaseUrl ?? DEFAULT_GITHUB_WEB_BASE_URL;
  const rawBase = opts.rawBaseUrl ?? DEFAULT_GITHUB_RAW_BASE_URL;
  const targetNorm = normalizeVersion(versionName) || versionName.trim().replace(/^v/i, "");
  const defaultReleaseUrl = FaserfGithubLinks.releaseTagUrl(repo, `v${targetNorm}`, webBase);

  let apiOk = false;
  try {
    const res = await doFetch(FaserfGithubLinks.releasesApiUrl(repo, 30, apiBase), {
      headers: { Accept: "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28" },
    });
    if (res.ok) {
      apiOk = true;
      const releases = (await res.json()) as ReleaseInfo[];
      const matched = releases.find((r) => versionsMatch(r.tag_name, targetNorm));
      if (matched?.body?.trim()) {
        return {
          versionName,
          releaseDate: extractIsoDate(matched.published_at),
          markdown: matched.body.trim(),
          source: "api",
          releaseUrl: matched.html_url || defaultReleaseUrl,
        };
      }
    }
  } catch {
    // Continue to Atom / raw CHANGELOG fallback
  }

  let atomMatch: { date: string | null; url: string | null; title: string } | null = null;
  try {
    const atomRes = await doFetch(FaserfGithubLinks.atomFeedUrl(repo, webBase));
    if (atomRes.ok) atomMatch = parseAtomEntry(await atomRes.text(), targetNorm);
  } catch {
    // Continue to raw CHANGELOG fallback
  }

  try {
    const rawRes = await doFetch(FaserfGithubLinks.rawFileUrl(repo, "CHANGELOG.md", branch, rawBase));
    if (rawRes.ok) {
      const section = extractMarkdownSection(await rawRes.text(), targetNorm);
      if (section) {
        return {
          versionName,
          releaseDate: section.date ?? atomMatch?.date ?? null,
          markdown: section.body,
          source: atomMatch && !apiOk ? "atom" : "raw",
          releaseUrl: atomMatch?.url ?? defaultReleaseUrl,
        };
      }
    }
  } catch {
    // Continue to bundled fallback
  }

  if (atomMatch) {
    return {
      versionName,
      releaseDate: atomMatch.date,
      markdown: atomMatch.title,
      source: "atom",
      releaseUrl: atomMatch.url ?? defaultReleaseUrl,
    };
  }

  const bundled = opts.bundledChangelogMarkdown?.trim() ?? "";
  const bundledSection = bundled ? extractMarkdownSection(bundled, targetNorm) : null;
  return {
    versionName,
    releaseDate: bundledSection?.date ?? null,
    markdown: bundledSection?.body ?? bundled,
    source: "cache",
    releaseUrl: defaultReleaseUrl,
  };
}
