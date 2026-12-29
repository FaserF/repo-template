import { createEscalation, escalateStep, snoozeEscalation } from './escalation.js';
import type { EscalationTier, NotificationEnvelope, WellbeingKind, WellbeingState } from './types.js';

export type WellbeingPreset = 'off' | 'relaxed' | 'balanced' | 'strict' | 'custom';
export type WellbeingPlatform = 'phone' | 'tv' | 'desktop' | 'web';
export type CircadianProfile = 'circadian_3stage' | 'fixed_evening' | 'all_day_mild' | 'custom';
export type CircadianScheduleMode = 'ha_sun' | 'manual';

export interface CircadianConfig {
  enabled: boolean;
  profile: CircadianProfile;
  schedule_mode: CircadianScheduleMode;
  day_start_min: number;
  evening_start_min: number;
  night_start_min: number;
  wind_down_start_min: number;
  morning_end_min: number;
  evening_kelvin: number;
  night_kelvin: number;
  wind_down_kelvin: number;
  night_dim_pct: number;
  wind_down_dim_pct: number;
  transition_minutes: number;
  wind_down_grayscale: boolean;
  reading_comfort: boolean;
  pause_during_hdr: boolean;
  cinema_pause_until_ms: number;
}

export interface ReminderPolicy {
  enabled: boolean;
  interval_min: number;
  snooze_min: 5 | 10 | 15 | 30;
  daily_cap: number;
  max_tier: EscalationTier;
  escalate_opt_in: boolean;
}

export interface ShortsPolicySync {
  daily_limit_enabled: boolean;
  daily_max_minutes: number;
  daily_max_items: number;
  session_limit_enabled: boolean;
  session_max_minutes: number;
  quiet_windows_enabled: boolean;
  dopamine_dimming_enabled: boolean;
}

export interface WellbeingSuppressionConfig {
  cinema: boolean;
  meeting: boolean;
  away: boolean;
  dnd: boolean;
  fullscreen_game: boolean;
}

export interface WellbeingHaEntities {
  sun: string;
  presence: string;
  cinema: string;
  meeting: string;
  co2: string;
  humidity: string;
  bias_light: string;
  room_lights: string;
}

export interface WellbeingHaHooks {
  enabled: boolean;
  light_entity: string;
  desk_entity: string;
  tts_entity: string;
  bias_light_enabled: boolean;
  bias_brightness_pct: number;
  bias_kelvin: number;
}

export interface DeviceOverride {
  circadian?: Partial<CircadianConfig>;
  reminders?: Partial<Record<WellbeingKind, Partial<ReminderPolicy>>>;
  tv_edge_dot_enabled?: boolean;
}

export interface WellbeingConfigV2 {
  schema_version: 2;
  preset: WellbeingPreset;
  enabled: boolean;
  tv_edge_dot_enabled: boolean;
  circadian: CircadianConfig;
  reminders: Record<WellbeingKind, ReminderPolicy>;
  suppression: WellbeingSuppressionConfig;
  device_overrides: Partial<Record<WellbeingPlatform, DeviceOverride>>;
  shorts_policy: ShortsPolicySync;
  ha_entities: WellbeingHaEntities;
  ha_hooks: WellbeingHaHooks;
}

export interface WellbeingHaContext {
  is_dark_outside: boolean;
  sunset_min: number | null;
  sunrise_min: number | null;
  presence_home: boolean;
  cinema_mode: boolean;
  in_meeting: boolean;
  suggest_ventilation: boolean;
  ha_connected: boolean;
}

export interface WellbeingReminderSnapshot {
  kind?: WellbeingKind;
  active_minutes: number;
  threshold_minutes: number;
  snooze_min: number;
  daily_cap: number;
  prompts_today: number;
  tier: EscalationTier | null;
  due: boolean;
  snoozed: boolean;
  snoozed_until: number;
  last_ack_at: number;
}

export interface WellbeingDailySummary {
  date: string;
  total_minutes: number;
  shorts_minutes: number;
  by_platform: Record<WellbeingPlatform, number>;
  breaks_acked: number;
  breaks_snoozed: number;
  hourly_minutes: number[];
}

export interface WellbeingAnalyticsSummary {
  ok: boolean;
  days: WellbeingDailySummary[];
  today: WellbeingDailySummary;
  total_7d_minutes: number;
  total_30d_minutes: number;
  avg_daily_minutes: number;
  peak_hour: number;
  break_compliance_pct: number;
}

export interface WellbeingSnapshotV2 {
  ok: boolean;
  user_id: string;
  platform?: WellbeingPlatform;
  total_screen_minutes: number;
  shorts_minutes: number;
  by_platform: Record<WellbeingPlatform, number>;
  suppressed: boolean;
  suppression_reasons: string[];
  cinema_paused: boolean;
  cinema_pause_until_ms: number;
  in_wind_down: boolean;
  late_night_dnd_minutes: number;
  ha_context: WellbeingHaContext;
  config: WellbeingConfigV2;
  effective_config: WellbeingConfigV2;
  reminders: Record<WellbeingKind, WellbeingReminderSnapshot>;
  states?: WellbeingState[];
  today_summary?: WellbeingDailySummary;
  updated_at: number;
}

export const DEFAULT_WELLBEING_PRESETS: Record<WellbeingKind, WellbeingState> = {
  stand_up: { kind: 'stand_up', enabled: false, interval_minutes: 60, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation('stand_up_gentle_to_firm') },
  eye_care_20_20_20: { kind: 'eye_care_20_20_20', enabled: false, interval_minutes: 30, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation('eye_care_firm') },
  hydration_stretch: { kind: 'hydration_stretch', enabled: false, interval_minutes: 90, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation('stand_up_gentle_to_firm') },
  shorts_limit: { kind: 'shorts_limit', enabled: false, interval_minutes: 30, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation('shorts_aggressive') },
};

export interface WellbeingTickResult {
  state: WellbeingState;
  envelope: NotificationEnvelope | null;
}

const COPY: Record<WellbeingKind, { title: string; body: string; badge: string }> = {
  stand_up: { title: 'Time to stand up', body: 'Stretch briefly and check your posture.', badge: 'POSTURE' },
  eye_care_20_20_20: { title: '20-20-20 Eye Break', body: 'Look about 6 m away for 20 seconds.', badge: 'EYES' },
  hydration_stretch: { title: 'Hydrate & Stretch', body: 'Drink water and loosen your shoulders.', badge: 'WELLBEING' },
  shorts_limit: { title: 'Shorts limit reached', body: 'Time for a mindful break from short video.', badge: 'SHORTS' },
};

export function evaluateWellbeingTick(state: WellbeingState, deltaMinutes: number, nowMs = Date.now()): WellbeingTickResult {
  if (!state.enabled) return { state, envelope: null };
  const elapsed = Math.max(0, state.elapsed_minutes + Math.max(0, deltaMinutes));
  if (state.snooze_until_ms > nowMs) {
    return { state: { ...state, elapsed_minutes: elapsed }, envelope: null };
  }
  if (elapsed < state.interval_minutes) {
    return { state: { ...state, elapsed_minutes: elapsed }, envelope: null };
  }
  const escalation = state.elapsed_minutes >= state.interval_minutes
    ? escalateStep(state.escalation)
    : createEscalation(state.escalation.preset);
  const nextState: WellbeingState = { ...state, elapsed_minutes: elapsed, escalation };
  const copy = COPY[state.kind];
  const critical = escalation.tier === 'critical_overlay';
  const envelope: NotificationEnvelope = {
    id: `wellbeing_${state.kind}`,
    replace_tag: 'wellbeing_break_unified',
    topic: 'wellbeing',
    title: copy.title,
    message: `${copy.body} (${elapsed} min)`,
    badge: copy.badge,
    triage_tier: critical ? 'critical' : escalation.tier === 'nagging' ? 'urgent' : escalation.tier === 'ambient' ? 'ambient' : 'normal',
    silent: escalation.tier === 'ambient',
    source: 'wellbeing',
    timestamp_ms: nowMs,
    escalation,
    actions: [
      { id: `wb:ack:${state.kind}`, label: 'Done', semantic_action: 'mark_done' },
      ...(escalation.snooze_count < escalation.max_snoozes ? [{ id: `wb:snooze:${state.kind}:15`, label: '15 min', semantic_action: 'snooze' }] : []),
    ],
  };
  return { state: nextState, envelope };
}

export function ackWellbeing(state: WellbeingState): WellbeingState {
  return { ...state, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation(state.escalation.preset) };
}

export function snoozeWellbeing(state: WellbeingState, snoozeMinutes = 15, nowMs = Date.now()): WellbeingState {
  const esc = snoozeEscalation(state.escalation);
  const until = esc.tier === 'critical_overlay' ? nowMs : nowMs + Math.max(1, snoozeMinutes) * 60_000;
  return { ...state, snooze_until_ms: until, escalation: esc };
}
