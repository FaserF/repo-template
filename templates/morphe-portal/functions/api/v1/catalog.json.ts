import {
  getReadToken,
  githubFetch,
  hasValidFeedToken,
  jsonResponse,
  type MorpheEnv,
} from "../_lib/github";

interface WorkflowRunSummary {
  id: number;
  run_number: number;
  status: string;
  conclusion: string | null;
  created_at: string;
  updated_at: string;
  html_url: string;
}

export const onRequestGet: PagesFunction<MorpheEnv> = async ({ env, request }) => {
  if (!hasValidFeedToken(request, env)) {
    return jsonResponse({ error: "Invalid or missing feed token" }, 401);
  }
  const url = new URL(request.url);
  const tokenParam = url.searchParams.get("token") || "";
  const staticRes = await env.ASSETS.fetch(new URL("/data/catalog.json", url.origin).toString());
  if (!staticRes.ok) {
    return jsonResponse({ error: "Catalog not found" }, 404);
  }

  let catalog: Record<string, unknown>;
  try {
    catalog = (await staticRes.json()) as Record<string, unknown>;
  } catch {
    return jsonResponse({ error: "Invalid catalog data" }, 502);
  }

  const repo = (env.GITHUB_REPO || "").trim();
  const ghToken = getReadToken(env);
  const workflow = (env.PATCH_WORKFLOW || "patch.yml").trim();
  let latestRuns: WorkflowRunSummary[] = [];
  if (repo && ghToken) {
    try {
      const runsRes = await githubFetch(
        `/repos/${repo}/actions/workflows/${encodeURIComponent(workflow)}/runs?per_page=3`,
        ghToken,
      );
      if (runsRes.ok) {
        const data = (await runsRes.json()) as { workflow_runs?: WorkflowRunSummary[] };
        latestRuns = (data.workflow_runs || []).map((r) => ({
          id: r.id,
          run_number: r.run_number,
          status: r.status,
          conclusion: r.conclusion,
          created_at: r.created_at,
          updated_at: r.updated_at,
          html_url: r.html_url,
        }));
      }
    } catch {
      // Non-fatal: static catalog remains valid even if workflow runs API is unavailable.
    }
  }

  if (tokenParam && Array.isArray(catalog.apps)) {
    const encoded = encodeURIComponent(tokenParam);
    catalog.apps = (catalog.apps as Array<Record<string, unknown>>).map((app) => {
      const dl = typeof app.download_url === "string" ? app.download_url : "";
      if (dl.startsWith("/api/download/") && !dl.includes("token=")) {
        return { ...app, download_url: `${dl}?token=${encoded}` };
      }
      return app;
    });
  }

  return new Response(
    JSON.stringify({
      ...catalog,
      latest_runs: latestRuns,
      latest_run: latestRuns[0] || null,
    }),
    {
      status: 200,
      headers: {
        "Content-Type": "application/json; charset=utf-8",
        "Cache-Control": "private, max-age=30",
      },
    },
  );
};
