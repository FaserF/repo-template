declare module "@faserf/ha-ui/vite-repo-meta" {
  import type { Plugin } from "vite";
  export function haRepoMetaPlugin(frontendDir?: string): Plugin;
}
