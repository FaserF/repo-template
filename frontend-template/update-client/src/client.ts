import type { UpdateChannel, UpdateCheckResult, UpdateSettings, UpdateStatusPayload } from "./types";

export class UpdateClient {
  constructor(private readonly baseUrl = "") {}

  private url(path: string): string {
    return `${this.baseUrl.replace(/\/$/, "")}${path}`;
  }

  async getStatus(): Promise<UpdateStatusPayload> {
    const res = await fetch(this.url("/api/update/status"), { credentials: "same-origin" });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return (await res.json()) as UpdateStatusPayload;
  }

  async check(force = false): Promise<UpdateCheckResult> {
    const res = await fetch(this.url("/api/update/check"), {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ force }),
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return (await res.json()) as UpdateCheckResult;
  }

  async install(): Promise<{ status: string }> {
    const res = await fetch(this.url("/api/update/install"), {
      method: "POST",
      credentials: "same-origin",
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return (await res.json()) as { status: string };
  }

  async updateSettings(patch: Partial<UpdateSettings>): Promise<UpdateSettings> {
    const res = await fetch(this.url("/api/update/settings"), {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(patch),
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return (await res.json()) as UpdateSettings;
  }

  async setChannel(channel: UpdateChannel): Promise<UpdateSettings> {
    return this.updateSettings({ channel });
  }

  async skipVersion(version: string | null): Promise<UpdateSettings> {
    return this.updateSettings({ skip_version: version });
  }

  subscribe(onEvent: (status: UpdateStatusPayload) => void): () => void {
    if (typeof EventSource !== "undefined") {
      const es = new EventSource(this.url("/api/update/events"));
      es.onmessage = (ev) => {
        try {
          onEvent(JSON.parse(ev.data) as UpdateStatusPayload);
        } catch {
          // ignore malformed keepalive payload
        }
      };
      return () => es.close();
    }
    const timer = setInterval(() => {
      void this.getStatus().then(onEvent).catch(() => undefined);
    }, 1000);
    return () => clearInterval(timer);
  }
}
