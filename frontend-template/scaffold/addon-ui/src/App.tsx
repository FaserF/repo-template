import { useState } from "react";
import { AddonShell, FaserfFooter, useAsyncView } from "@faserf/addon-ui";

interface AddonStatus {
  healthy: boolean;
  version: string;
}

async function fetchStatus(): Promise<AddonStatus> {
  const res = await fetch("./api/status");
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return (await res.json()) as AddonStatus;
}

export function App() {
  const [refreshKey, setRefreshKey] = useState(0);
  const status = useAsyncView<AddonStatus>({
    fetcher: fetchStatus,
    deps: [refreshKey],
    isEmpty: (data) => !data,
  });

  return (
    <AddonShell title="__TITLE__" eco="ha">
      <main className="mx-auto max-w-5xl p-4 sm:p-6">
        {status.state === "loading" && (
          <p className="text-sm text-[var(--faserf-text-muted)]">Loading status...</p>
        )}
        {status.state === "error" && (
          <div role="alert" className="rounded-xl border border-[var(--faserf-err)] p-4">
            <p className="font-semibold">Unable to load add-on status</p>
            <button
              type="button"
              className="mt-2 min-h-[44px] rounded-lg bg-[var(--faserf-accent)] px-4 text-[var(--faserf-on-accent)]"
              onClick={() => setRefreshKey((k) => k + 1)}
            >
              Retry
            </button>
          </div>
        )}
        {status.state === "data" && status.data && (
          <section className="rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-5">
            <h1 className="text-xl font-semibold">__TITLE__</h1>
            <p className="mt-1 text-sm tabular-nums text-[var(--faserf-text-muted)]">
              Version {status.data.version} · {status.data.healthy ? "Healthy" : "Degraded"}
            </p>
          </section>
        )}
      </main>
      <FaserfFooter repoUrl="https://github.com/FaserF/__REPO__" />
    </AddonShell>
  );
}
