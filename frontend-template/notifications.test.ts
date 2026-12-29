import { describe, expect, it } from 'vitest';
import {
  ackWellbeing,
  createEscalation,
  DEFAULT_WELLBEING_PRESETS,
  evaluateWellbeingTick,
  snoozeEscalation,
  snoozeWellbeing,
} from './notifications/src/index.js';

describe('@faserf/notifications', () => {
  it('escalates shorts_aggressive to critical_overlay after snooze cap', () => {
    let spec = createEscalation('shorts_aggressive');
    expect(spec.tier).toBe('nagging');
    spec = snoozeEscalation(spec);
    expect(spec.tier).toBe('nagging');
    spec = snoozeEscalation(spec);
    expect(spec.tier).toBe('critical_overlay');
    expect(spec.hold_to_dismiss_ms).toBe(3000);
  });

  it('defaults stand_up to calm-first opt-in and triggers once enabled', () => {
    expect(DEFAULT_WELLBEING_PRESETS.stand_up.enabled).toBe(false);
    expect(evaluateWellbeingTick(DEFAULT_WELLBEING_PRESETS.stand_up, 65, 1000).envelope).toBeNull();
    const start = { ...DEFAULT_WELLBEING_PRESETS.stand_up, enabled: true };
    const tick = evaluateWellbeingTick(start, 60, 1000);
    expect(tick.envelope?.topic).toBe('wellbeing');
    expect(tick.envelope?.source).toBe('wellbeing');
    const snoozed = snoozeWellbeing(tick.state, 15, 1000);
    expect(snoozed.snooze_until_ms).toBeGreaterThan(1000);
    const acked = ackWellbeing(snoozed);
    expect(acked.elapsed_minutes).toBe(0);
  });
});
