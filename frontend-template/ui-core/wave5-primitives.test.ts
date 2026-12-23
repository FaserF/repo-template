import { describe, expect, it, vi } from "vitest";
import { createSubmitGuard, attachFormValidation } from "./src/form-validation";
import "./src/components/connector-badge";
import "./src/components/peer-onboarding";

describe("Wave 5 centralized UI primitives", () => {
  it("prevents concurrent rapid-click double submissions via createSubmitGuard", async () => {
    const guard = createSubmitGuard();
    const btn = document.createElement("button");
    let runs = 0;
    let resolveTask!: () => void;
    const first = guard.run(
      () =>
        new Promise<string>((resolve) => {
          runs += 1;
          resolveTask = () => resolve("ok");
        }),
      btn,
    );
    expect(guard.busy).toBe(true);
    expect(btn.disabled).toBe(true);
    expect(btn.getAttribute("aria-busy")).toBe("true");

    const second = await guard.run(async () => {
      runs += 1;
      return "dup";
    }, btn);
    expect(second).toBeUndefined();
    expect(runs).toBe(1);

    resolveTask();
    expect(await first).toBe("ok");
    expect(guard.busy).toBe(false);
    expect(btn.disabled).toBe(false);
    expect(btn.hasAttribute("aria-busy")).toBe(false);
  });

  it("synchronizes aria-invalid and conditional aria-describedby on interaction", () => {
    document.body.innerHTML = `
      <form id="f">
        <label for="u">URL</label>
        <input id="u" type="url" required data-error="u-err" />
        <span id="u-err">Enter a valid URL</span>
      </form>
    `;
    const form = document.getElementById("f")!;
    const input = document.getElementById("u") as HTMLInputElement;
    const detach = attachFormValidation(form);

    expect(input.getAttribute("aria-invalid")).toBe("false");
    expect(input.getAttribute("aria-describedby")).toBeNull();

    input.value = "not-a-url";
    input.dispatchEvent(new Event("input", { bubbles: true }));
    input.dispatchEvent(new Event("invalid", { bubbles: true }));
    expect(input.getAttribute("aria-invalid")).toBe("true");
    expect(input.getAttribute("aria-describedby")).toBe("u-err");

    input.value = "https://example.com";
    input.dispatchEvent(new Event("input", { bubbles: true }));
    expect(input.getAttribute("aria-invalid")).toBe("false");
    expect(input.getAttribute("aria-describedby")).toBeNull();
    detach();
  });

  it("renders faserf-connector-badge and emits reauth event", async () => {
    const el = document.createElement("faserf-connector-badge") as HTMLElement & {
      service: string;
      status: string;
      latencyMs: number;
      updateComplete: Promise<boolean>;
    };
    el.service = "hermes";
    el.status = "auth_required";
    el.latencyMs = 42;
    const onReauth = vi.fn();
    el.addEventListener("reauth", onReauth);
    document.body.append(el);
    await el.updateComplete;

    const btn = el.shadowRoot?.querySelector("button.action") as HTMLButtonElement | null;
    expect(btn).toBeTruthy();
    btn?.click();
    expect(onReauth).toHaveBeenCalledTimes(1);
    el.remove();
  });

  it("validates manual URL submission in faserf-peer-onboarding", async () => {
    const el = document.createElement("faserf-peer-onboarding") as HTMLElement & {
      peers: unknown[];
      updateComplete: Promise<boolean>;
    };
    el.peers = [];
    const onManual = vi.fn();
    el.addEventListener("manual-connect", onManual);
    document.body.append(el);
    await el.updateComplete;

    const input = el.shadowRoot?.querySelector('input[type="url"]') as HTMLInputElement;
    const form = el.shadowRoot?.querySelector("form.manual") as HTMLFormElement;
    input.value = "ftp://invalid.local";
    input.dispatchEvent(new Event("input"));
    form.dispatchEvent(new Event("submit", { cancelable: true }));
    await el.updateComplete;
    expect(onManual).not.toHaveBeenCalled();

    input.value = "https://peer.local:8080/";
    input.dispatchEvent(new Event("input"));
    form.dispatchEvent(new Event("submit", { cancelable: true }));
    await el.updateComplete;
    expect(onManual).toHaveBeenCalledTimes(1);
    el.remove();
  });
});
