import type { Plugin } from "vite";

const VIRTUAL_ID = "virtual:ha-repo-meta";
const RESOLVED_ID = "\0" + VIRTUAL_ID;

type LoadFn = (this: unknown, id: string) => unknown;

/**
 * Lazy proxy for `@faserf/ha-ui/vite-repo-meta`: the ha-ui package (optional peer) is only
 * imported when a module actually requests `virtual:ha-repo-meta`, so non-HA consumers never
 * need it installed and the config factory stays synchronous.
 */
export function lazyHaRepoMetaPlugin(frontendDir = process.cwd()): Plugin {
  let inner: Promise<Plugin> | undefined;
  const getInner = (): Promise<Plugin> => {
    inner ??= import("@faserf/ha-ui/vite-repo-meta").then(
      (mod: { haRepoMetaPlugin: (dir?: string) => Plugin }) => mod.haRepoMetaPlugin(frontendDir),
    );
    return inner;
  };
  return {
    name: "faserf:ha-repo-meta",
    resolveId(id) {
      if (id === VIRTUAL_ID) return RESOLVED_ID;
      return undefined;
    },
    async load(id) {
      if (id !== RESOLVED_ID) return undefined;
      const plugin = await getInner();
      const hook = plugin.load as LoadFn | { handler: LoadFn } | undefined;
      const fn = typeof hook === "function" ? hook : hook?.handler;
      if (!fn) throw new Error("@faserf/ha-ui/vite-repo-meta: plugin has no load hook");
      return (await fn.call(this, id)) as string | undefined;
    },
  };
}
