import {
  getWriteToken,
  githubFetch,
  hasValidFeedToken,
  jsonResponse,
  type MorpheEnv,
} from "./_lib/github";

export const onRequestPost: PagesFunction<MorpheEnv> = async ({ env, request }) => {
  if (!hasValidFeedToken(request, env)) {
    return jsonResponse({ error: "Invalid or missing feed token" }, 401);
  }
  const repo = (env.GITHUB_REPO || "").trim();
  const token = getWriteToken(env);
  const workflow = (env.PATCH_WORKFLOW || "patch.yml").trim();
  const branch = (env.GITHUB_BRANCH || "master").trim();
  if (!repo || !token) {
    return jsonResponse({ error: "GITHUB_WRITE_TOKEN not configured" }, 403);
  }

  let body: { target_apps?: string; force_full_rebuild?: boolean; skip_deploy?: boolean } = {};
  try {
    body = await request.json();
  } catch {
    return jsonResponse({ error: "Invalid JSON body" }, 400);
  }

  const inputs: Record<string, string> = {
    force_full_rebuild: String(Boolean(body.force_full_rebuild)),
    target_apps: typeof body.target_apps === "string" ? body.target_apps.trim() : "",
    skip_deploy: String(Boolean(body.skip_deploy)),
  };

  const res = await githubFetch(
    `/repos/${repo}/actions/workflows/${encodeURIComponent(workflow)}/dispatches`,
    token,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ ref: branch, inputs }),
    },
  );

  if (res.status !== 204 && !res.ok) {
    const errText = await res.text();
    return jsonResponse({ error: `Dispatch failed (${res.status}): ${errText.slice(0, 200)}` }, 502);
  }
  return jsonResponse({ ok: true, ref: branch, inputs }, 202);
};
