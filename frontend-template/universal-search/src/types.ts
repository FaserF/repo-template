// SPDX-License-Identifier: MIT
export type SearchScopeId =
  | "all"
  | "apps"
  | "smart_home"
  | "settings"
  | "scrum"
  | "hermes"
  | "integrations"
  | "finance"
  | "paperless"
  | "music"
  | "media"
  | "store"
  | "files"
  | "system"
  | "people"
  | "google"
  | "ai";

export type SearchResultKind =
  | "app"
  | "ha_device"
  | "ha_scene_script"
  | "ha_area"
  | "launcher_setting"
  | "scrum_task"
  | "hermes_memory"
  | "hermes_session"
  | "hermes_wiki"
  | "integrated_app"
  | "finance_metric"
  | "finance_invoice"
  | "paperless_doc"
  | "music_track"
  | "media_item"
  | "store_app"
  | "system_action"
  | "calculator_converter"
  | "contact"
  | "app_shortcut"
  | "google_suggestion"
  | "plugin_hit"
  | "ai_answer"
  | "local_file"
  | "calendar_event"
  | "instant_answer"
  | "in_app_search"
  | "direct_url"
  | "system_setting";

export type UserContextMode = "home" | "transit" | "car" | "work" | "away" | "vacation";

export type SearchActionTarget = "ha_assist" | "google_ai" | "google_web" | "gemini" | "hermes_chat";

export interface SearchCommandDef {
  command: string;
  aliases: string[];
  scope: SearchScopeId;
  labelEn: string;
  labelDe: string;
}

export interface ParsedSearchQuery {
  raw: string;
  cleanQuery: string;
  scope: SearchScopeId;
  isExplicitCommand: boolean;
  isAiQuestion: boolean;
  showCommandPalette: boolean;
}

export interface UniversalSearchItem<TPayload = unknown> {
  id: string;
  kind: SearchResultKind;
  scope: SearchScopeId;
  title: string;
  subtitle?: string;
  badge?: string;
  iconKey?: string;
  imageUrl?: string;
  baseScore: number;
  payload?: TPayload;
}

export interface SearchSectionGroup<TPayload = unknown> {
  scope: SearchScopeId;
  title: string;
  items: UniversalSearchItem<TPayload>[];
  overflowItems: UniversalSearchItem<TPayload>[];
  totalAvailableCount: number;
  sectionScore: number;
}

export interface UniversalSearchConfig {
  appOnlyMaxQueryLength: number;
  fullLocalMinQueryLength: number;
  externalMinQueryLength: number;
  explicitExternalMinQueryLength: number;
  externalDebounceMs: number;
  explicitDebounceMs: number;
  asyncTimeoutMs: number;
  topHitThreshold: number;
  explicitTopHitThreshold: number;
  relativeScoreCutoffRatio: number;
  relativeScoreCutoffAnchor: number;
  minAbsoluteScoreFloor: number;
  maxVisibleSections: number;
  defaultSectionCap: number;
  appsSectionCap: number;
  explicitSectionCap: number;
  zeroQueryMaxApps: number;
  zeroQueryMaxRecents: number;
}

export const DEFAULT_SEARCH_CONFIG: UniversalSearchConfig = {
  appOnlyMaxQueryLength: 2,
  fullLocalMinQueryLength: 3,
  externalMinQueryLength: 4,
  explicitExternalMinQueryLength: 2,
  externalDebounceMs: 280,
  explicitDebounceMs: 200,
  asyncTimeoutMs: 2400,
  topHitThreshold: 116.0,
  explicitTopHitThreshold: 80.0,
  relativeScoreCutoffRatio: 0.52,
  relativeScoreCutoffAnchor: 85.0,
  minAbsoluteScoreFloor: 24.0,
  maxVisibleSections: 4,
  defaultSectionCap: 4,
  appsSectionCap: 8,
  explicitSectionCap: 20,
  zeroQueryMaxApps: 6,
  zeroQueryMaxRecents: 5,
};

export interface UniversalSearchState<TPayload = unknown> {
  parsed: ParsedSearchQuery;
  topHit: UniversalSearchItem<TPayload> | null;
  sections: SearchSectionGroup<TPayload>[];
  hiddenSections: SearchSectionGroup<TPayload>[];
  zeroQueryApps: UniversalSearchItem<TPayload>[];
  recentQueries: string[];
  isAppOnlyMode: boolean;
  isLoadingLive: boolean;
}

export interface SearchActionSuggestion {
  target: SearchActionTarget;
  label: string;
  query: string;
  isPrimary: boolean;
}

export interface InAppDeepSearchTarget {
  id: string;
  labelEn: string;
  labelDe: string;
  androidPackage: string;
  urlTemplate: string;
  iconKey: string;
}

export const IN_APP_DEEP_SEARCH_TARGETS: InAppDeepSearchTarget[] = [
  { id: "youtube", labelEn: "YouTube", labelDe: "YouTube", androidPackage: "com.google.android.youtube", urlTemplate: "https://www.youtube.com/results?search_query={query}", iconKey: "media" },
  { id: "maps", labelEn: "Google Maps", labelDe: "Google Maps", androidPackage: "com.google.android.apps.maps", urlTemplate: "https://www.google.com/maps/search/{query}", iconKey: "map" },
  { id: "spotify", labelEn: "Spotify", labelDe: "Spotify", androidPackage: "com.spotify.music", urlTemplate: "https://open.spotify.com/search/{query}", iconKey: "music" },
  { id: "play_store", labelEn: "Play Store", labelDe: "Play Store", androidPackage: "com.android.vending", urlTemplate: "https://play.google.com/store/search?q={query}&c=apps", iconKey: "store" },
  { id: "chrome", labelEn: "Chrome", labelDe: "Chrome", androidPackage: "com.android.chrome", urlTemplate: "https://www.google.com/search?q={query}", iconKey: "google" },
  { id: "whatsapp", labelEn: "WhatsApp", labelDe: "WhatsApp", androidPackage: "com.whatsapp", urlTemplate: "https://wa.me/?text={query}", iconKey: "chat" },
  { id: "contacts", labelEn: "Contacts", labelDe: "Kontakte", androidPackage: "com.google.android.contacts", urlTemplate: "https://contacts.google.com/search/{query}", iconKey: "person" },
  { id: "gmail", labelEn: "Gmail", labelDe: "Gmail", androidPackage: "com.google.android.gm", urlTemplate: "https://mail.google.com/mail/u/0/#search/{query}", iconKey: "mail" },
  { id: "calendar", labelEn: "Calendar", labelDe: "Kalender", androidPackage: "com.google.android.calendar", urlTemplate: "https://calendar.google.com/calendar/u/0/r/search?q={query}", iconKey: "calendar" },
];
