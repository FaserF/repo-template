import type { ReleaseInfo, UpdateChannel } from "./types";

export const MUTABLE_TAGS = new Set([
  "latest",
  "main",
  "master",
  "edge",
  "nightly",
  "snapshot",
  "canary",
  "dev",
]);

const BRACKET_META_RE = /\s*[([].*?[)\]]/g;
const VARIANT_SUFFIX_RE = /-(alpine|slim|bookworm|bullseye|jammy|noble)$/i;
const PREFIX_BEFORE_VER_RE = /^[a-zA-Z][a-zA-Z0-9._-]*?-v?(?=\d+\.)/;
const DEV_SHA_RE = /^dev-[0-9a-f]{4,}$/i;
const CORE_SPLIT_RE = /^(\d+(?:\.\d+)*)(.*)$/;
const TOKEN_RE = /[0-9]+|[a-zA-Z]+/g;
const DEV_TAG_RE = /(^|[-.])dev([-.]|\d|$)/i;
const BETA_TAG_RE = /-(alpha|a|beta|b|rc)([-.]?\d+)?/i;

const STAGE_ALIASES: Record<string, string> = { a: "alpha", b: "beta" };
const STAGE_RANK: Record<string, number> = { dev: 0, alpha: 1, beta: 2, rc: 3, post: 5 };

export function isMutableTag(tag?: string | null): boolean {
  if (!tag) return false;
  return MUTABLE_TAGS.has(tag.trim().toLowerCase());
}

export function formatVersionBadge(version: string): string {
  const clean = version.trim();
  if (!clean) return "";
  if (/^[vV]\d/.test(clean)) return clean;
  return `v${clean}`;
}

export function normalizeVersion(version?: string | null): string {
  if (!version) return "";
  let cleaned = String(version).replace(BRACKET_META_RE, "").trim();
  if (!cleaned) return "";
  const plusIdx = cleaned.indexOf("+");
  if (plusIdx >= 0) cleaned = cleaned.slice(0, plusIdx).trim();
  if (!DEV_SHA_RE.test(cleaned)) {
    cleaned = cleaned.replace(PREFIX_BEFORE_VER_RE, "");
  }
  if (cleaned.length >= 2 && (cleaned[0] === "v" || cleaned[0] === "V") && /\d/.test(cleaned[1])) {
    cleaned = cleaned.slice(1);
  }
  cleaned = cleaned.replace(VARIANT_SUFFIX_RE, "").trim();
  return cleaned;
}

function tokenizePre(pre: string): Array<number | string> {
  const out: Array<number | string> = [];
  for (const part of pre.replace(/^[._-]+|[._-]+$/g, "").split(/[._-]+/)) {
    if (!part) continue;
    const matches = part.match(TOKEN_RE) ?? [];
    for (const tok of matches) {
      if (/^\d+$/.test(tok)) out.push(Number(tok));
      else {
        const low = tok.toLowerCase();
        out.push(STAGE_ALIASES[low] ?? low);
      }
    }
  }
  return out;
}

function parseParts(version: string): { core: number[]; pre: Array<number | string> } | null {
  const norm = normalizeVersion(version);
  if (!norm || isMutableTag(norm) || DEV_SHA_RE.test(norm)) return null;
  const m = norm.match(CORE_SPLIT_RE);
  if (!m) return null;
  const core = m[1].split(".").map((n) => Number(n));
  const preRaw = m[2].trim();
  if (!preRaw || preRaw.startsWith("+")) return { core, pre: [] };
  if (preRaw.startsWith("_") || /(?:^|[-_.])latest$/i.test(preRaw)) return null;
  return { core, pre: tokenizePre(preRaw) };
}

function compareCore(a: number[], b: number[]): number {
  const len = Math.max(a.length, b.length);
  for (let i = 0; i < len; i++) {
    const av = a[i] ?? 0;
    const bv = b[i] ?? 0;
    if (av !== bv) return av < bv ? -1 : 1;
  }
  return 0;
}

function comparePre(a: Array<number | string>, b: Array<number | string>): number {
  if (!a.length && !b.length) return 0;
  if (!a.length) return b[0] === "post" ? -1 : 1;
  if (!b.length) return a[0] === "post" ? 1 : -1;

  if (typeof a[0] === "string" && typeof b[0] === "string") {
    const ra = STAGE_RANK[a[0]];
    const rb = STAGE_RANK[b[0]];
    if (ra !== undefined && rb !== undefined && ra !== rb) return ra < rb ? -1 : 1;
  }

  const len = Math.min(a.length, b.length);
  for (let i = 0; i < len; i++) {
    const ia = a[i];
    const ib = b[i];
    if (ia === ib) continue;
    if (typeof ia === "number" && typeof ib === "number") return ia < ib ? -1 : 1;
    if (typeof ia === "number" && typeof ib === "string") return -1;
    if (typeof ia === "string" && typeof ib === "number") return 1;
    return String(ia) < String(ib) ? -1 : 1;
  }
  if (a.length === b.length) return 0;
  return a.length < b.length ? -1 : 1;
}

export function compareVersions(
  a?: string | null,
  b?: string | null,
  opts?: { aPublished?: string; bPublished?: string },
): number | null {
  if (!a || !b || isMutableTag(a) || isMutableTag(b)) return null;
  const na = normalizeVersion(a);
  const nb = normalizeVersion(b);
  if (DEV_SHA_RE.test(na) || DEV_SHA_RE.test(nb)) {
    const ta = opts?.aPublished ? Date.parse(opts.aPublished) : Number.NaN;
    const tb = opts?.bPublished ? Date.parse(opts.bPublished) : Number.NaN;
    if (Number.isNaN(ta) || Number.isNaN(tb)) return null;
    if (ta === tb) return 0;
    return ta < tb ? -1 : 1;
  }
  const pa = parseParts(a);
  const pb = parseParts(b);
  if (!pa || !pb) return null;
  const c = compareCore(pa.core, pb.core);
  return c !== 0 ? c : comparePre(pa.pre, pb.pre);
}

export function classifyRelease(rel: ReleaseInfo): UpdateChannel {
  const norm = normalizeVersion(rel.tag_name);
  if (DEV_SHA_RE.test(norm) || DEV_TAG_RE.test(norm)) return "dev";
  if (rel.prerelease || BETA_TAG_RE.test(norm)) return "beta";
  return "stable";
}

export function channelAllows(channel: UpdateChannel, relChannel: UpdateChannel): boolean {
  if (channel === "dev") return true;
  if (channel === "beta") return relChannel === "stable" || relChannel === "beta";
  return relChannel === "stable";
}

export function selectCandidate(
  releases: ReleaseInfo[],
  opts: {
    channel?: UpdateChannel;
    installedVersion: string;
    requireAsset?: boolean;
    skipVersion?: string | null;
  },
): { target: ReleaseInfo | null; between: ReleaseInfo[]; skippedVersion: string | null } {
  const channel = opts.channel ?? "stable";
  const eligible = releases.filter((rel) => {
    if (rel.draft || isMutableTag(rel.tag_name)) return false;
    if (!channelAllows(channel, classifyRelease(rel))) return false;
    if (opts.requireAsset && !(rel.assets?.length)) return false;
    if (opts.installedVersion) {
      const cmp = compareVersions(rel.tag_name, opts.installedVersion);
      if (cmp === null || cmp <= 0) return false;
    }
    return true;
  });

  eligible.sort((a, b) => {
    const c = compareVersions(b.tag_name, a.tag_name, {
      aPublished: b.published_at,
      bPublished: a.published_at,
    });
    if (c !== null && c !== 0) return c;
    return (b.published_at ?? "").localeCompare(a.published_at ?? "");
  });

  if (!eligible.length) return { target: null, between: [], skippedVersion: null };
  const target = eligible[0];
  if (opts.skipVersion) {
    const ns = normalizeVersion(opts.skipVersion).toLowerCase();
    const nt = normalizeVersion(target.tag_name).toLowerCase();
    if (ns && (ns === nt || compareVersions(target.tag_name, opts.skipVersion) === 0)) {
      return { target: null, between: [], skippedVersion: target.tag_name };
    }
  }
  return { target, between: eligible, skippedVersion: null };
}
