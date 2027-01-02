import React, { useEffect, useMemo, useState } from "react";
import { Keyboard, Search } from "lucide-react";
import { ModalSheet } from "./ModalSheet";

export interface ShortcutItem {
  keys: string[];
  description: string;
  group?: string;
}

export interface KeyboardShortcutsModalProps {
  open: boolean;
  onClose: () => void;
  shortcuts: ShortcutItem[];
  title?: string;
  enableGlobalHotkey?: boolean;
  onToggle?: () => void;
  searchable?: boolean;
  searchPlaceholder?: string;
  emptyMessage?: string;
}

export function KeyboardShortcutsModal({
  open,
  onClose,
  shortcuts,
  title = "Keyboard Shortcuts",
  enableGlobalHotkey = true,
  onToggle,
  searchable = false,
  searchPlaceholder = "Filter shortcuts…",
  emptyMessage = "No matching shortcuts.",
}: KeyboardShortcutsModalProps) {
  const [query, setQuery] = useState("");

  useEffect(() => {
    if (!open) setQuery("");
  }, [open]);

  useEffect(() => {
    if (!enableGlobalHotkey || !onToggle) return;
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      const isInput =
        target?.tagName === "INPUT" ||
        target?.tagName === "TEXTAREA" ||
        target?.tagName === "SELECT" ||
        target?.isContentEditable;
      if (isInput) return;
      if (e.key === "?" && !e.ctrlKey && !e.metaKey) {
        e.preventDefault();
        onToggle();
      }
    };
    globalThis.window?.addEventListener("keydown", onKeyDown);
    return () => globalThis.window?.removeEventListener("keydown", onKeyDown);
  }, [enableGlobalHotkey, onToggle]);

  const grouped = useMemo(() => {
    const q = query.trim().toLowerCase();
    const filtered = q
      ? shortcuts.filter(
          (item) =>
            item.description.toLowerCase().includes(q) ||
            (item.group ?? "").toLowerCase().includes(q) ||
            item.keys.some((k) => k.toLowerCase().includes(q)),
        )
      : shortcuts;
    return filtered.reduce<Record<string, ShortcutItem[]>>((acc, item) => {
      const key = item.group || "General";
      (acc[key] ??= []).push(item);
      return acc;
    }, {});
  }, [query, shortcuts]);

  const entries = Object.entries(grouped);

  return (
    <ModalSheet open={open} onClose={onClose} title={title} maxWidthClass="max-w-lg">
      <div className="space-y-4">
        {searchable && (
          <div className="relative">
            <Search
              className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-[var(--faserf-text-muted)]"
              aria-hidden="true"
            />
            <input
              type="search"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={searchPlaceholder}
              aria-label={searchPlaceholder}
              className="min-h-[44px] w-full rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] py-2 pl-9 pr-3 text-sm text-[var(--faserf-text)] placeholder:text-[var(--faserf-text-muted)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--faserf-focus-ring)]"
            />
          </div>
        )}
        {entries.length === 0 ? (
          <p className="py-6 text-center text-sm text-[var(--faserf-text-muted)]">{emptyMessage}</p>
        ) : (
          entries.map(([group, items]) => (
            <div key={group} className="space-y-2">
              <h4 className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-[var(--faserf-text-muted)]">
                <Keyboard className="h-3.5 w-3.5" aria-hidden="true" />
                {group}
              </h4>
              <ul className="divide-y divide-[var(--faserf-border)] rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)]">
                {items.map((item) => (
                  <li key={`${group}:${item.description}`} className="flex items-center justify-between gap-3 px-3 py-2 text-sm">
                    <span className="text-[var(--faserf-text)]">{item.description}</span>
                    <span className="flex shrink-0 items-center gap-1">
                      {item.keys.map((k) => (
                        <kbd
                          key={k}
                          className="rounded-md border border-[var(--faserf-border-strong,var(--faserf-border))] bg-[var(--faserf-surface-3)] px-1.5 py-0.5 font-mono text-[11px] text-[var(--faserf-text)]"
                        >
                          {k}
                        </kbd>
                      ))}
                    </span>
                  </li>
                ))}
              </ul>
            </div>
          ))
        )}
      </div>
    </ModalSheet>
  );
}
