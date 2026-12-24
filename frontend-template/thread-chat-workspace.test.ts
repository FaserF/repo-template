import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { formatRoleBadge } from "./addon-ui/ThreadChatWorkspace";

describe("ThreadChatWorkspace & upgraded ChatStream", () => {
  it("maps RBAC numeric levels to concise role badges", () => {
    expect(formatRoleBadge(10)).toBe("Member");
    expect(formatRoleBadge(20)).toBe("Mod");
    expect(formatRoleBadge(30)).toBe("Mod+");
    expect(formatRoleBadge(40)).toBe("Owner");
    expect(formatRoleBadge(100)).toBe("Admin");
  });

  it("includes expandable details, CopyTextButton, HITL confirmation, and SSE draft streaming", () => {
    const chatSrc = readFileSync(resolve(__dirname, "addon-ui/ChatStream.tsx"), "utf-8");
    const wsSrc = readFileSync(resolve(__dirname, "addon-ui/ThreadChatWorkspace.tsx"), "utf-8");

    expect(chatSrc.split("\n").length).toBeLessThanOrEqual(250);
    expect(wsSrc.split("\n").length).toBeLessThanOrEqual(250);

    expect(chatSrc).toContain("CopyTextButton");
    expect(chatSrc).toContain('data-expandable="true"');
    expect(chatSrc).toContain('data-sse-draft="true"');
    expect(chatSrc).toContain("Erledigt:");
    expect(chatSrc).toContain("pendingConfirm");

    expect(wsSrc).toContain('data-pinned-card="true"');
    expect(wsSrc).toContain('addEventListener("draft"');
    expect(wsSrc).toContain('addEventListener("pin_update"');
  });
});
