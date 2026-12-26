import { describe, expect, it } from "vitest";
import {
  MAX_AMBIENT_STATUS_PILLS,
  computeAmbientDwellMs,
  selectAmbientSpotlightStage,
} from "./ui-core/src/ambient-feed";

describe("ambient-feed unified spotlight selector", () => {
  it("renders single card when calm and caps status pills to 3", () => {
    const nowMs = 1_800_000_000_000;
    const stage = selectAmbientSpotlightStage({
      items: [
        { id: "b1", kind: "ai_briefing", triage_tier: "ambient", badge: "BRIEFING", icon: "✦", title: "Good evening", created_at_ms: nowMs },
        { id: "f1", kind: "fleet_critical", triage_tier: "normal", badge: "FLEET", icon: "🤖", title: "26/26 containers up" },
      ],
      statusPills: ["⚡ 220 W", "💡 2 lights", "📅 Sync 14:00", "Extra"],
      fleetPill: "🤖 1 task",
      nowMs,
      localHour: 19,
    });
    expect(stage.has_pinned_alert).toBe(false);
    expect(stage.primary_card?.id).toBe("b1");
    expect(stage.secondary_card).toBeNull();
    expect(stage.status_pills.length).toBe(MAX_AMBIENT_STATUS_PILLS);
    expect(stage.all_items.some((i) => i.title.includes("containers"))).toBe(false);
  });

  it("splits to 2 cards on urgent/live item, redacts chat, and doubles dwell", () => {
    const stage = selectAmbientSpotlightStage({
      items: [
        { id: "cam", kind: "camera_alert", triage_tier: "urgent", badge: "DOORBELL", icon: "📷", title: "Front door", subtitle: "Ring" },
        { id: "msg", kind: "notification", triage_tier: "normal", badge: "WhatsApp", icon: "💬", title: "Alice", subtitle: "Secret 9999", topic: "comms", occurrence_count: 2 },
      ],
      toggles: { living_room_chat_privacy: true },
    });
    expect(stage.has_pinned_alert).toBe(true);
    expect(stage.primary_card?.id).toBe("cam");
    expect(stage.secondary_card?.subtitle).toBe("2 new messages");
    expect(computeAmbientDwellMs(15, stage.primary_card)).toBe(30_000);
  });
});
