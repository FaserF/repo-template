import { useCallback, useEffect, useState } from "react";

export type AddonThemeMode = "auto" | "dark" | "oled" | "light" | "minimal";

export const ADDON_THEME_STORAGE_KEY = "faserf_addon_theme";

function resolveTheme(mode: AddonThemeMode): "dark" | "oled" | "light" {
  if (mode === "light") return "light";
  if (mode === "oled") return "oled";
  if (mode === "dark" || mode === "minimal") return "dark";
  if (typeof globalThis.matchMedia === "function") {
    return globalThis.matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark";
  }
  return "dark";
}

export function useFaserfTheme(initial: AddonThemeMode = "auto", storageKey = ADDON_THEME_STORAGE_KEY) {
  const [theme, setThemeState] = useState<AddonThemeMode>(() => {
    try {
      const saved = globalThis.localStorage?.getItem(storageKey);
      if (saved === "auto" || saved === "light" || saved === "dark" || saved === "oled" || saved === "minimal") {
        return saved;
      }
    } catch {
      // Storage unavailable
    }
    return initial;
  });

  useEffect(() => {
    const root = globalThis.document?.documentElement;
    if (!root) return;

    const apply = () => {
      const resolved = resolveTheme(theme);
      root.setAttribute("data-theme", resolved);
      root.setAttribute("data-faserf-theme", theme === "auto" ? resolved : theme);
      root.setAttribute("data-faserf-theme-pref", theme);
    };

    apply();
    try {
      globalThis.localStorage?.setItem(storageKey, theme);
    } catch {
      // Storage unavailable
    }

    if (theme === "auto" && typeof globalThis.matchMedia === "function") {
      const mql = globalThis.matchMedia("(prefers-color-scheme: light)");
      mql.addEventListener?.("change", apply);
      return () => mql.removeEventListener?.("change", apply);
    }
    return undefined;
  }, [theme, storageKey]);

  const cycleTheme = useCallback(() => {
    const order: AddonThemeMode[] = ["auto", "dark", "oled", "light", "minimal"];
    setThemeState((prev) => order[(order.indexOf(prev) + 1) % order.length]);
  }, []);

  return { theme, setTheme: setThemeState, cycleTheme };
}
