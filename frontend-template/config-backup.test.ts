import { describe, expect, it, vi } from "vitest";
import {
  AutoBackup24hController,
  computeConfigDiff,
  createLauncherConfigDocument,
  decryptSecretsWebCrypto,
  filterConfigSections,
  parseConfigJsonText,
} from "./ui-core/src/config-backup";

describe("config-backup", () => {
  it("scrubs secrets and encrypts them with AES-256-GCM", async () => {
    const doc = await createLauncherConfigDocument({
      platform: "web_pwa",
      deviceId: "web-1",
      deviceName: "Web Test",
      appVersion: "1.0.0",
      sections: {
        common: { ecosystem: { haUrl: "https://ha.example.com", haToken: "secret-abc" } },
        web: { theme: "dark", language: "de" },
      },
      passphrase: "unit-test-passphrase",
    });
    expect(doc.sections.common?.ecosystem).toEqual({ haUrl: "https://ha.example.com" });
    expect(doc.secretsEnc?.alg).toBe("AES-256-GCM");
    const decrypted = await decryptSecretsWebCrypto(doc.secretsEnc!, "unit-test-passphrase");
    expect(decrypted["common.ecosystem.haToken"]).toBe("secret-abc");
    const reparsed = parseConfigJsonText(JSON.stringify(doc));
    expect(reparsed.meta.contentSha256).toBe(doc.meta.contentSha256);
  });

  it("filters sections and computes diff", async () => {
    const doc = await createLauncherConfigDocument({
      platform: "web_pwa",
      deviceId: "web-1",
      deviceName: "Web Test",
      appVersion: "1.0.0",
      sections: {
        web: { theme: "dark", pinnedNavRoutes: ["/home"], featureOverrides: { media: true } },
        plugins: { enabledIds: ["demo"] },
      },
    });
    const layoutOnly = filterConfigSections(doc, ["layout"]);
    expect(layoutOnly.web).toEqual({ pinnedNavRoutes: ["/home"] });
    expect(layoutOnly.plugins).toBeUndefined();
    const diff = computeConfigDiff(doc);
    expect(diff.sectionSummaries.length).toBeGreaterThanOrEqual(3);
  });

  it("deduplicates 24h auto-backups by SHA-256", async () => {
    let clock = 1_000_000;
    const upload = vi.fn().mockResolvedValue({ unchanged: false });
    const build = async () =>
      createLauncherConfigDocument({
        platform: "web_pwa",
        deviceId: "web-dedup-test",
        deviceName: "Web",
        appVersion: "1.0.0",
        sections: { web: { theme: "dark" } },
      });
    localStorage.removeItem("faserf_autobackup_web-dedup-test");
    const ctrl = new AutoBackup24hController("web-dedup-test", build, upload, () => true, () => clock);

    const first = await ctrl.runIfDue(false);
    expect(first.ran).toBe(true);
    expect(upload).toHaveBeenCalledTimes(1);

    clock += 60_000;
    const tooSoon = await ctrl.runIfDue(false);
    expect(tooSoon.skipped).toBe("not_due");

    clock += 25 * 60 * 60 * 1000;
    const unchanged = await ctrl.runIfDue(false);
    expect(unchanged.skipped).toBe("unchanged");
    expect(upload).toHaveBeenCalledTimes(1);
  });
});
