import { getAuthenticatedUser, getReadToken, getWriteToken, hasSsoAccess, jsonResponse, type MorpheEnv } from "./_lib/github";

export const onRequestGet: PagesFunction<MorpheEnv> = async ({ env, request }) => {
  const repo = (env.GITHUB_REPO || "").trim();
  const hasRead = Boolean(getReadToken(env));
  const hasWrite = Boolean(getWriteToken(env));
  const ssoOk = hasSsoAccess(request, env);
  const ssoRequired = (env.REQUIRE_SSO_AUTH || "false").trim().toLowerCase() === "true";
  return jsonResponse({
    repo,
    release_tag: (env.RELEASE_TAG || "latest").trim(),
    patch_workflow: (env.PATCH_WORKFLOW || "patch.yml").trim(),
    can_read: hasRead && (!ssoRequired || ssoOk),
    can_write: hasWrite && ssoOk,
    sso_required: ssoRequired,
    sso_authenticated: ssoOk,
    sso_user: getAuthenticatedUser(request) || null,
    feed_auth_required: Boolean((env.FEED_ACCESS_TOKEN || "").trim()),
  });
};
