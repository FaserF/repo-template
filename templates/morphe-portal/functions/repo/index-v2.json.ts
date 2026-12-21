import { hasValidFeedToken, jsonResponse, type MorpheEnv } from "../api/_lib/github";

export const onRequestGet: PagesFunction<MorpheEnv> = async ({ env, request }) => {
  if (!hasValidFeedToken(request, env)) {
    return jsonResponse({ error: "Invalid or missing feed token" }, 401);
  }
  const url = new URL(request.url);
  const token = url.searchParams.get("token") || "";
  const staticUrl = new URL("/repo/index-v2.json", url.origin);
  const assetRes = await env.ASSETS.fetch(staticUrl.toString());
  if (!assetRes.ok) {
    return jsonResponse({ error: "F-Droid feed not found" }, 404);
  }
  const raw = await assetRes.text();
  if (!token) {
    return new Response(raw, {
      status: 200,
      headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
    });
  }
  const encoded = encodeURIComponent(token);
  const rewritten = raw.replace(/\/api\/download\/([a-zA-Z0-9._-]+)/g, `/api/download/$1?token=${encoded}`);
  return new Response(rewritten, {
    status: 200,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
};
