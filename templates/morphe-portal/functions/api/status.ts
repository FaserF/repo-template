import { getReadToken, getWriteToken, jsonResponse, type MorpheEnv } from "./_lib/github";

export const onRequestGet: PagesFunction<MorpheEnv> = async ({ env }) => {
  const repo = (env.GITHUB_REPO || "").trim();
  const hasRead = Boolean(getReadToken(env));
  const hasWrite = Boolean(getWriteToken(env));
  return jsonResponse({
    repo,
    release_tag: (env.RELEASE_TAG || "latest").trim(),
    patch_workflow: (env.PATCH_WORKFLOW || "patch.yml").trim(),
    can_read: hasRead,
    can_write: hasWrite,
    feed_auth_required: Boolean((env.FEED_ACCESS_TOKEN || "").trim()),
  });
};
