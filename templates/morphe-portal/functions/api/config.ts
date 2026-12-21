import { getReadToken, getWriteToken, githubFetch, hasSsoAccess, jsonResponse, type MorpheEnv } from "./_lib/github";

interface RepoFile {
  sha: string;
  content: string;
}

async function readRepoJson<T>(repo: string, path: string, branch: string, token: string): Promise<{ data: T; sha: string }> {
  const res = await githubFetch(`/repos/${repo}/contents/${path}?ref=${encodeURIComponent(branch)}`, token);
  if (!res.ok) {
    throw new Error(`Failed reading ${path} (${res.status})`);
  }
  const file = (await res.json()) as RepoFile;
  const decoded = atob(file.content.replace(/\s+/g, ""));
  return { data: JSON.parse(decoded) as T, sha: file.sha };
}

async function writeRepoJson(
  repo: string,
  path: string,
  branch: string,
  token: string,
  value: unknown,
  sha: string,
  message: string,
): Promise<void> {
  const encoded = btoa(JSON.stringify(value, null, 2) + "\n");
  const res = await githubFetch(`/repos/${repo}/contents/${path}`, token, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ message, content: encoded, sha, branch }),
  });
  if (!res.ok) {
    const text = await res.text();
    throw new Error(`Failed writing ${path} (${res.status}): ${text.slice(0, 200)}`);
  }
}

export const onRequestGet: PagesFunction<MorpheEnv> = async ({ env }) => {
  const repo = (env.GITHUB_REPO || "").trim();
  const branch = (env.GITHUB_BRANCH || "master").trim();
  const token = getReadToken(env);
  if (!repo || !token) return jsonResponse({ error: "Not configured" }, 503);

  try {
    const [patchCfg, archCfg] = await Promise.all([
      readRepoJson<{ patch_list?: unknown[] }>(repo, "patch-config.json", branch, token),
      readRepoJson<unknown[]>(repo, "arch-config.json", branch, token),
    ]);
    return jsonResponse({ patch_list: patchCfg.data.patch_list || [], arches: archCfg.data || [] });
  } catch (err) {
    return jsonResponse({ error: err instanceof Error ? err.message : "Read failed" }, 502);
  }
};

export const onRequestPut: PagesFunction<MorpheEnv> = async ({ env, request }) => {
  if (!hasSsoAccess(request, env)) {
    return jsonResponse({ error: "SSO authentication required" }, 401);
  }
  const repo = (env.GITHUB_REPO || "").trim();
  const branch = (env.GITHUB_BRANCH || "master").trim();
  const token = getWriteToken(env);
  if (!repo || !token) return jsonResponse({ error: "GITHUB_WRITE_TOKEN not configured" }, 403);

  let body: { patch_list?: unknown; arches?: unknown };
  try {
    body = await request.json();
  } catch {
    return jsonResponse({ error: "Invalid JSON body" }, 400);
  }
  if (!Array.isArray(body.patch_list) || !Array.isArray(body.arches)) {
    return jsonResponse({ error: "patch_list and arches must be arrays" }, 400);
  }

  try {
    const [patchCur, archCur] = await Promise.all([
      readRepoJson(repo, "patch-config.json", branch, token),
      readRepoJson(repo, "arch-config.json", branch, token),
    ]);
    await writeRepoJson(
      repo,
      "patch-config.json",
      branch,
      token,
      { patch_list: body.patch_list },
      patchCur.sha,
      "chore(portal): update patch-config.json",
    );
    await writeRepoJson(
      repo,
      "arch-config.json",
      branch,
      token,
      body.arches,
      archCur.sha,
      "chore(portal): update arch-config.json",
    );
    return jsonResponse({ ok: true });
  } catch (err) {
    return jsonResponse({ error: err instanceof Error ? err.message : "Write failed" }, 502);
  }
};
