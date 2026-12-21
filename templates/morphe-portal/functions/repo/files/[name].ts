import { streamReleaseAsset, type MorpheEnv } from "../../api/_lib/github";

export const onRequestGet: PagesFunction<MorpheEnv> = async ({ params, env, request }) => {
  const rawName = Array.isArray(params.name) ? params.name[0] : String(params.name || "");
  return streamReleaseAsset(decodeURIComponent(rawName), env, request);
};
