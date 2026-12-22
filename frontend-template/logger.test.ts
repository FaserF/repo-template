import { describe, expect, it, vi } from "vitest";
import {
  createFaserfLogger,
  installGlobalErrorHandlers,
  redactClientLog,
  sanitizeUrlForLog,
} from "./ui-core/src/logger";

describe("@faserf/ui-core logger", () => {
  it("redacts secrets and query tokens", () => {
    const cleaned = redactClientLog("Bearer abcdefgh123456 password=mysecret alice@example.com");
    expect(cleaned).not.toContain("abcdefgh123456");
    expect(cleaned).not.toContain("mysecret");
    expect(cleaned).not.toContain("alice@example.com");
    expect(cleaned).toContain("[REDACTED_TOKEN]");
    expect(cleaned).toContain("[REDACTED_EMAIL]");

    const url = sanitizeUrlForLog("https://example.org/api/data?token=secret123&ok=1");
    expect(url).toContain("token=%5BREDACTED%5D");
    expect(url).toContain("ok=1");
  });

  it("respects level filtering and forwards errors to backend endpoint", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({ ok: true }), { status: 200 }));
    const logger = createFaserfLogger({
      source: "test-ui",
      level: "info",
      forwardLevel: "warning",
      endpoint: "/api/logs/client",
      console: false,
      fetchFn: fetchMock,
    });

    logger.debug("ignored debug");
    logger.info("visible info");
    logger.error("boom token=secretval");
    await logger.flush();

    expect(logger.getEntries().map((e) => e.level)).toEqual(["info", "error"]);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(String(init.body)).not.toContain("secretval");
    expect(String(init.body)).toContain('"origin":"frontend"');

    logger.dispose();
  });

  it("captures global window error events and cleans up on teardown", () => {
    const logger = createFaserfLogger({ source: "app", level: "debug", console: false });
    const dispose = installGlobalErrorHandlers(logger);

    window.dispatchEvent(new ErrorEvent("error", { message: "Unhandled boom", filename: "app.js", lineno: 7, colno: 3 }));
    expect(logger.getEntries().some((e) => e.message.includes("Unhandled boom"))).toBe(true);

    dispose();
    logger.clear();
    window.dispatchEvent(new ErrorEvent("error", { message: "After teardown" }));
    expect(logger.getEntries()).toHaveLength(0);
    logger.dispose();
  });
});
