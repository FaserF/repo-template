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

export function applyTranslations(dict: Record<string, string>, root: ParentNode = document): void {
  root.querySelectorAll<HTMLElement>("[data-i18n]").forEach((el) => {
    const key = el.getAttribute("data-i18n");
    if (key && Object.prototype.hasOwnProperty.call(dict, key)) {
      el.textContent = dict[key];
    }
  });
  root.querySelectorAll<HTMLElement>("[data-i18n-html]").forEach((el) => {
    const key = el.getAttribute("data-i18n-html");
    if (key && Object.prototype.hasOwnProperty.call(dict, key)) {
      el.innerHTML = dict[key];
    }
  });
  root.querySelectorAll<HTMLElement>("[data-i18n-placeholder]").forEach((el) => {
    const key = el.getAttribute("data-i18n-placeholder");
    if (key && Object.prototype.hasOwnProperty.call(dict, key)) {
      el.setAttribute("placeholder", dict[key]);
    }
  });
}
