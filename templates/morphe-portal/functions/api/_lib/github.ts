export interface MorpheEnv {
  GITHUB_REPO?: string;
  GITHUB_BRANCH?: string;
  GITHUB_READ_TOKEN?: string;
  GITHUB_WRITE_TOKEN?: string;
  RELEASE_TAG?: string;
  PATCH_WORKFLOW?: string;
  FEED_ACCESS_TOKEN?: string;
  ASSETS: { fetch(req: Request | string): Promise<Response> };
}

export function jsonResponse(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

export function getReadToken(env: MorpheEnv): string {
  return (env.GITHUB_READ_TOKEN || env.GITHUB_WRITE_TOKEN || "").trim();
}

export function getWriteToken(env: MorpheEnv): string {
  return (env.GITHUB_WRITE_TOKEN || "").trim();
}

export function hasValidFeedToken(request: Request, env: MorpheEnv): boolean {
  const expected = (env.FEED_ACCESS_TOKEN || "").trim();
  if (!expected) return true;
  const url = new URL(request.url);
  const authHeader = (request.headers.get("Authorization") || "").trim();
  const bearer = authHeader.toLowerCase().startsWith("bearer ")
    ? authHeader.slice(7).trim()
    : "";
  const supplied =
    url.searchParams.get("token") ||
    request.headers.get("X-Feed-Token") ||
    bearer ||
    "";
  if (supplied.length !== expected.length) return false;
  let diff = 0;
  for (let i = 0; i < expected.length; i += 1) {
    diff |= supplied.charCodeAt(i) ^ expected.charCodeAt(i);
  }
  return diff === 0;
}

export async function githubFetch(
  path: string,
  token: string,
  init: RequestInit = {},
): Promise<Response> {
  const headers = new Headers(init.headers);
  headers.set("Accept", headers.get("Accept") || "application/vnd.github+json");
  headers.set("User-Agent", "automorph-pages-proxy/1.0");
  if (token) headers.set("Authorization", `Bearer ${token}`);
  return fetch(`https://api.github.com${path}`, { ...init, headers });
}

export function isAllowedAssetName(name: string): boolean {
  if (!name || name.includes("/") || name.includes("\\") || name.includes("..")) {
    return false;
  }
  return /^[a-zA-Z0-9._-]+\.(apk|json)$/.test(name);
}

export async function streamReleaseAsset(
  name: string,
  env: MorpheEnv,
  request: Request,
): Promise<Response> {
  if (!hasValidFeedToken(request, env)) {
    return jsonResponse({ error: "Invalid or missing feed token" }, 401);
  }
  if (!isAllowedAssetName(name)) {
    return jsonResponse({ error: "Invalid asset filename" }, 400);
  }
  const repo = (env.GITHUB_REPO || "").trim();
  const tag = (env.RELEASE_TAG || "latest").trim();
  const token = getReadToken(env);
  if (!repo || !token) {
    return jsonResponse({ error: "GitHub proxy not configured" }, 503);
  }

  const relRes = await githubFetch(`/repos/${repo}/releases/tags/${encodeURIComponent(tag)}`, token);
  if (!relRes.ok) {
    return jsonResponse({ error: `Failed to fetch release (${relRes.status})` }, 502);
  }
  const release = (await relRes.json()) as {
    assets?: Array<{ name: string; url: string; content_type?: string; size?: number }>;
  };
  const asset = (release.assets || []).find((a) => a.name === name);
  if (!asset) {
    return jsonResponse({ error: "Asset not found" }, 404);
  }

  const binRes = await fetch(asset.url, {
    headers: {
      Authorization: `Bearer ${token}`,
      Accept: "application/octet-stream",
      "User-Agent": "automorph-pages-proxy/1.0",
    },
    redirect: "follow",
  });
  if (!binRes.ok || !binRes.body) {
    return jsonResponse({ error: `Failed to download asset (${binRes.status})` }, 502);
  }

  const outHeaders = new Headers();
  outHeaders.set(
    "Content-Type",
    name.endsWith(".apk") ? "application/vnd.android.package-archive" : "application/json",
  );
  outHeaders.set("Content-Disposition", `attachment; filename="${name}"`);
  if (asset.size) outHeaders.set("Content-Length", String(asset.size));
  outHeaders.set("Cache-Control", "private, max-age=300");

  return new Response(binRes.body, { status: 200, headers: outHeaders });
}
