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

const ALLOWED_INLINE_TAGS = new Set(["b", "strong", "i", "em", "code", "br", "span", "a"]);
const SAFE_HREF_RE = /^(?:https?:\/\/|mailto:|\/(?!\/)|#)/i;

/**
 * Strips disallowed tags, event handlers, and unsafe URLs from an HTML string.
 * Used as a pure fallback and for safe unit testing without assigning raw innerHTML.
 */
export function sanitizeInlineHtml(raw: string): string {
  const input = String(raw ?? "");
  if (!input.includes("<")) return input;
  // Drop script/style/iframe/object/embed blocks and their contents first
  let cleaned = input.replace(
    /<(script|style|iframe|object|embed|svg|math)\b[^>]*>[\s\S]*?<\/\1>/gi,
    "",
  );
  // Strip remaining tags unless strictly allowlisted
  cleaned = cleaned.replace(/<\/?([a-zA-Z][a-zA-Z0-9-]*)\b([^>]*)>/g, (_match, tagName, rawAttrs) => {
    const tag = String(tagName).toLowerCase();
    if (!ALLOWED_INLINE_TAGS.has(tag)) return "";
    const isClosing = _match.startsWith("</");
    if (isClosing) return tag === "br" ? "" : `</${tag}>`;
    if (tag === "br") return "<br>";
    if (tag !== "a") return `<${tag}>`;
    const hrefMatch = String(rawAttrs).match(/\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))/i);
    const href = (hrefMatch?.[1] ?? hrefMatch?.[2] ?? hrefMatch?.[3] ?? "").trim();
    if (!href || !SAFE_HREF_RE.test(href)) return "<a>";
    const escapedHref = href.replace(/&/g, "&amp;").replace(/"/g, "&quot;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
    const targetBlank = /\btarget\s*=\s*["']?_blank["']?/i.test(String(rawAttrs));
    return targetBlank
      ? `<a href="${escapedHref}" target="_blank" rel="noopener noreferrer">`
      : `<a href="${escapedHref}">`;
  });
  return cleaned;
}

function appendSanitizedInlineNodes(el: HTMLElement, value: string): void {
  const sanitized = sanitizeInlineHtml(value);
  if (!sanitized.includes("<")) {
    el.textContent = sanitized;
    return;
  }
  const elWithSetHtml = el as HTMLElement & {
    setHTML?: (html: string, opts?: { sanitizer: { elements: string[]; attributes: string[] } }) => void;
  };
  if (typeof elWithSetHtml.setHTML === "function") {
    elWithSetHtml.setHTML(sanitized, {
      sanitizer: {
        elements: [...ALLOWED_INLINE_TAGS],
        attributes: ["href", "target", "rel"],
      },
    });
    return;
  }
  if (typeof DOMParser !== "undefined") {
    const parsed = new DOMParser().parseFromString(sanitized, "text/html");
    const doc = el.ownerDocument || globalThis.document;
    if (!doc || typeof doc.createTextNode !== "function") {
      el.textContent = sanitized.replace(/<[^>]*>/g, "");
      return;
    }
    const cloneSafe = (node: Node): Node | null => {
      if (node.nodeType === 3) return doc.createTextNode(node.nodeValue || "");
      if (node.nodeType !== 1) return null;
      const src = node as Element;
      const tag = src.tagName.toLowerCase();
      if (!ALLOWED_INLINE_TAGS.has(tag)) return null;
      const out = doc.createElement(tag);
      if (tag === "a") {
        const href = (src.getAttribute("href") || "").trim();
        if (href && SAFE_HREF_RE.test(href)) out.setAttribute("href", href);
        if (src.getAttribute("target") === "_blank") {
          out.setAttribute("target", "_blank");
          out.setAttribute("rel", "noopener noreferrer");
        }
      }
      for (const child of Array.from(src.childNodes)) {
        const cloned = cloneSafe(child);
        if (cloned) out.appendChild(cloned);
      }
      return out;
    };
    const nodes = Array.from(parsed.body.childNodes)
      .map(cloneSafe)
      .filter((n): n is Node => n !== null);
    if (typeof el.replaceChildren === "function") {
      el.replaceChildren(...nodes);
    } else if (typeof el.appendChild === "function") {
      el.textContent = "";
      for (const n of nodes) el.appendChild(n);
    } else {
      el.textContent = sanitized.replace(/<[^>]*>/g, "");
    }
    return;
  }
  el.textContent = sanitized.replace(/<[^>]+>/g, "");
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
    if (value !== undefined) appendSanitizedInlineNodes(el, value);
  });
  root.querySelectorAll<HTMLElement>("[data-i18n-placeholder]").forEach((el) => {
    const key = el.getAttribute("data-i18n-placeholder");
    if (!key) return;
    const value = resolveTranslation(dict, key, lang);
    if (value !== undefined) el.setAttribute("placeholder", value);
  });
}
