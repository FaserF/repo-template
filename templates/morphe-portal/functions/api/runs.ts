import {
  getReadToken,
  githubFetch,
  hasValidFeedToken,
  jsonResponse,
  type MorpheEnv,
} from "./_lib/github";

export const onRequestGet: PagesFunction<MorpheEnv> = async ({ env, request }) => {
  if (!hasValidFeedToken(request, env)) {
    return jsonResponse({ error: "Invalid or missing feed token" }, 401);
  }
  const repo = (env.GITHUB_REPO || "").trim();
  const token = getReadToken(env);
  const workflow = (env.PATCH_WORKFLOW || "patch.yml").trim();
  if (!repo || !token) {
    return jsonResponse({ runs: [], error: "GitHub read token not configured" }, 200);
  }

  const res = await githubFetch(
    `/repos/${repo}/actions/workflows/${encodeURIComponent(workflow)}/runs?per_page=15`,
    token,
  );
  if (!res.ok) {
    return jsonResponse({ error: `GitHub API error (${res.status})`, runs: [] }, 502);
  }

  const payload = (await res.json()) as {
    workflow_runs?: Array<{
      id: number;
      run_number: number;
      name: string;
      event: string;
      status: string;
      conclusion: string | null;
      created_at: string;
      updated_at: string;
      html_url: string;
    }>;
  };

  const runs = (payload.workflow_runs || []).map((r) => ({
    id: r.id,
    run_number: r.run_number,
    name: r.name,
    event: r.event,
    status: r.status,
    conclusion: r.conclusion,
    created_at: r.created_at,
    updated_at: r.updated_at,
    html_url: r.html_url,
  }));

  return jsonResponse({ runs });
};
