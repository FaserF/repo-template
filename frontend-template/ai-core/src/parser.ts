/**
 * Robust LLM output parsing helpers aligned with `shared/ai-spec/omniroute-spec.json`.
 */

const THINK_TAG_RE = /<think\b[^>]*>[\s\S]*?<\/think>/gi;
const UNCLOSED_THINK_RE = /<think\b[^>]*>[\s\S]*$/gi;
const OUTER_FENCE_RE = /^\s*```(?:[a-zA-Z0-9_+-]+)?\s*\r?\n?([\s\S]*?)\r?\n?```\s*$/;
const EMBEDDED_FENCE_RE = /```(?:json|[a-zA-Z0-9_+-]+)?\s*\r?\n?([\s\S]*?)\r?\n?```/i;

/** Strip `<think>...</think>` reasoning blocks (including unclosed trailing tags). */
export function stripThinkTags(text: string): string {
  if (!text) return "";
  return text.replace(THINK_TAG_RE, "").replace(UNCLOSED_THINK_RE, "").trim();
}

/** Unwrap surrounding or embedded markdown code fences when present. */
export function stripCodeFences(text: string): string {
  if (!text) return "";
  const trimmed = text.trim();
  const outer = OUTER_FENCE_RE.exec(trimmed);
  if (outer) return outer[1].trim();
  const embedded = EMBEDDED_FENCE_RE.exec(trimmed);
  if (embedded) return embedded[1].trim();
  return trimmed;
}

/** Extract the first balanced JSON object (`{...}`) or array (`[...]`) from text. */
export function extractBalancedJson(text: string): string | null {
  if (!text) return null;
  const cleaned = stripCodeFences(stripThinkTags(text));
  let start = -1;
  let openCh = "";
  let closeCh = "";
  for (let i = 0; i < cleaned.length; i += 1) {
    const ch = cleaned[i];
    if (ch === "{") {
      start = i;
      openCh = "{";
      closeCh = "}";
      break;
    }
    if (ch === "[") {
      start = i;
      openCh = "[";
      closeCh = "]";
      break;
    }
  }
  if (start === -1) return null;

  let depth = 0;
  let inString = false;
  let escaped = false;
  for (let i = start; i < cleaned.length; i += 1) {
    const ch = cleaned[i];
    if (inString) {
      if (escaped) {
        escaped = false;
      } else if (ch === "\\") {
        escaped = true;
      } else if (ch === '"') {
        inString = false;
      }
      continue;
    }
    if (ch === '"') {
      inString = true;
    } else if (ch === openCh) {
      depth += 1;
    } else if (ch === closeCh) {
      depth -= 1;
      if (depth === 0) return cleaned.slice(start, i + 1);
    }
  }
  return null;
}

/** Strip think tags and code fences, then parse JSON (falling back to balanced scan). */
export function parseLlmJson<T = unknown>(text: string, fallback: T | null = null): T | null {
  if (!text) return fallback;
  const cleaned = stripCodeFences(stripThinkTags(text));
  if (!cleaned) return fallback;
  try {
    return JSON.parse(cleaned) as T;
  } catch {
    const extracted = extractBalancedJson(cleaned);
    if (!extracted) return fallback;
    try {
      return JSON.parse(extracted) as T;
    } catch {
      return fallback;
    }
  }
}

/** Extract assistant text from OpenAI/OmniRoute chat or legacy completion payloads. */
export function extractChoiceContent(payload: Record<string, unknown> | null | undefined): string {
  const choices = payload?.choices;
  if (!Array.isArray(choices) || choices.length === 0) return "";
  const first = choices[0] as Record<string, unknown> | undefined;
  const message = first?.message as Record<string, unknown> | undefined;
  if (message) {
    const content = flattenParts(message.content);
    if (content.trim()) return content;
    const reasoning = flattenParts(message.reasoning_content);
    if (reasoning.trim()) return reasoning;
  }
  return typeof first?.text === "string" ? first.text : "";
}

function flattenParts(value: unknown): string {
  if (typeof value === "string") return value;
  if (Array.isArray(value)) {
    return value
      .map((part) => {
        if (typeof part === "string") return part;
        if (part && typeof part === "object" && typeof (part as { text?: unknown }).text === "string") {
          return (part as { text: string }).text;
        }
        return "";
      })
      .join("");
  }
  return "";
}
