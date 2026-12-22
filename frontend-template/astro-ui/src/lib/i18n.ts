export type SupportedLang = "de" | "en";

export const LANG_STORAGE_KEY = "faserf_lang";

export function getStoredLang(fallback: SupportedLang = "de"): SupportedLang {
  if (typeof window === "undefined") return fallback;
  try {
    const saved = window.localStorage.getItem(LANG_STORAGE_KEY);
    if (saved === "de" || saved === "en") return saved;
  } catch {
    // Storage blocked
  }
  const nav = (window.navigator?.language || "").toLowerCase();
  return nav.startsWith("en") ? "en" : fallback;
}

export const DEFAULT_CHROME_STRINGS: Record<SupportedLang, Record<string, string>> = {
  en: {
    "a11y.skipToContent": "Skip to content",
    "nav.more": "More",
    "pwa.installTitle": "Install this app for faster access",
    "pwa.installBtn": "Install",
    "pwa.iosHint": "Add this page to your Home Screen via Share -> Add to Home Screen.",
    "noCookie.title": "No tracking cookies",
    "noCookie.description": "No tracking cookies — local storage is used only for theme and language preferences.",
    "noCookie.ok": "OK",
    "noCookie.accept": "Follow on GitHub",
    "noCookie.decline": "No thanks",
  },
  de: {
    "a11y.skipToContent": "Zum Inhalt springen",
    "nav.more": "Mehr",
    "pwa.installTitle": "Als App installieren für schnelleren Zugriff",
    "pwa.installBtn": "Installieren",
    "pwa.iosHint": "Füge diese Seite über Teilen -> Zum Home-Bildschirm hinzu.",
    "noCookie.title": "Keine Tracking-Cookies",
    "noCookie.description": "Keine Tracking-Cookies — lokaler Speicher wird nur für Theme und Sprache genutzt.",
    "noCookie.ok": "OK",
    "noCookie.accept": "Auf GitHub folgen",
    "noCookie.decline": "Nein danke",
  },
};

export function resolveTranslation(
  dict: Record<string, string>,
  key: string,
  lang?: SupportedLang
): string | undefined {
  if (Object.prototype.hasOwnProperty.call(dict, key)) {
    const val = dict[key];
    if (val !== undefined && val !== null && val !== key) return val;
  }
  const resolvedLang = lang ?? getStoredLang("en");
  return DEFAULT_CHROME_STRINGS[resolvedLang]?.[key];
}

export function applyTranslations(
  dict: Record<string, string>,
  root: ParentNode = document,
  lang?: SupportedLang
): void {
  root.querySelectorAll<HTMLElement>("[data-i18n]").forEach((el) => {
    const key = el.getAttribute("data-i18n");
    if (!key) return;
    const value = resolveTranslation(dict, key, lang);
    if (value !== undefined) el.textContent = value;
  });
  root.querySelectorAll<HTMLElement>("[data-i18n-html]").forEach((el) => {
    const key = el.getAttribute("data-i18n-html");
    if (!key) return;
    const value = resolveTranslation(dict, key, lang);
    if (value !== undefined) el.innerHTML = value;
  });
  root.querySelectorAll<HTMLElement>("[data-i18n-placeholder]").forEach((el) => {
    const key = el.getAttribute("data-i18n-placeholder");
    if (!key) return;
    const value = resolveTranslation(dict, key, lang);
    if (value !== undefined) el.setAttribute("placeholder", value);
  });
}
