import DOMPurify from "dompurify";
import { Marked } from "marked";

export interface MarkdownRenderOptions {
  /** Optional GitHub owner/repo for auto-linking #123 issues/PRs and @mentions. */
  githubRepo?: string;
}

function escapeAttr(val: string): string {
  return val.replace(/&/g, "&amp;").replace(/"/g, "&quot;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
}

function autoLinkGitHub(html: string, githubRepo?: string): string {
  let out = html;
  if (githubRepo) {
    out = out.replace(
      /(^|[\s(>])#(\d{1,6})(?=\b)/g,
      (_m, pre: string, num: string) =>
        `${pre}<a href="https://github.com/${escapeAttr(githubRepo)}/issues/${num}" target="_blank" rel="noopener noreferrer">#${num}</a>`,
    );
  }
  out = out.replace(
    /(^|[\s(>])@([a-zA-Z0-9](?:[a-zA-Z0-9-]{0,38}))(?=\b)/g,
    (_m, pre: string, user: string) =>
      `${pre}<a href="https://github.com/${escapeAttr(user)}" target="_blank" rel="noopener noreferrer">@${user}</a>`,
  );
  return out;
}

/** Render GitHub-Flavored Markdown to sanitized HTML safe for innerHTML / unsafeHTML. */
export function renderMarkdown(md: string, opts: MarkdownRenderOptions = {}): string {
  const parser = new Marked({
    gfm: true,
    breaks: false,
    renderer: {
      html({ text }) {
        return escapeAttr(text);
      },
      link({ href, title, text }) {
        if (href && /^file:\/\//i.test(href)) {
          return `<button type="button" class="ha-file-badge" data-copy-path="${escapeAttr(href)}" title="Tap to copy path">${text}</button>`;
        }
        const safeHref = href && /^https?:\/\//i.test(href) ? escapeAttr(href) : "";
        const titleAttr = title ? ` title="${escapeAttr(title)}"` : "";
        if (!safeHref) return text;
        return `<a href="${safeHref}" target="_blank" rel="noopener noreferrer"${titleAttr}>${text}</a>`;
      },
      image({ href, title, text }) {
        const safeSrc = href && /^https?:\/\//i.test(href) ? escapeAttr(href) : "";
        if (!safeSrc) return text ? escapeAttr(text) : "";
        const titleAttr = title ? ` title="${escapeAttr(title)}"` : "";
        return `<img src="${safeSrc}" alt="${escapeAttr(text || "")}" loading="lazy" style="max-width:100%;height:auto;border-radius:8px"${titleAttr} />`;
      },
    },
  });

  const rawHtml = parser.parse(md || "") as string;
  const linked = autoLinkGitHub(rawHtml, opts.githubRepo);
  if (typeof DOMPurify?.sanitize === "function" && DOMPurify.isSupported) {
    return DOMPurify.sanitize(linked, {
      ADD_ATTR: ["target", "rel", "loading", "data-copy-path"],
      ALLOW_UNKNOWN_PROTOCOLS: false,
    });
  }
  return linked;
}
