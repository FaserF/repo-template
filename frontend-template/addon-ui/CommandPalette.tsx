import React, { useEffect, useMemo, useState } from "react";

export interface AddonCommandItem {
  id: string;
  title: string;
  subtitle?: string;
  group?: string;
  shortcut?: string;
  onSelect: () => void;
}

export interface CommandPaletteProps {
  open: boolean;
  items: AddonCommandItem[];
  onClose: () => void;
  placeholder?: string;
}

export function CommandPalette({
  open,
  items,
  onClose,
  placeholder = "Search views, actions...",
}: CommandPaletteProps) {
  const [query, setQuery] = useState("");

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return items.slice(0, 20);
    return items
      .filter((it) => `${it.title} ${it.subtitle ?? ""} ${it.group ?? ""}`.toLowerCase().includes(q))
      .slice(0, 25);
  }, [items, query]);

  if (!open) return null;

  return (
    <div
      role="dialog"
      aria-modal="true"
      className="fixed inset-0 z-[90] flex items-start justify-center bg-black/55 px-4 pt-[12vh] backdrop-blur-md"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="faserf-glass w-full max-w-lg overflow-hidden rounded-2xl border border-white/15 shadow-2xl">
        <div className="flex items-center gap-3 border-b border-white/10 px-4 py-3">
          <span className="opacity-60">⌕</span>
          <input
            type="search"
            autoFocus
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && filtered.length > 0) {
                const first = filtered[0];
                setQuery("");
                onClose();
                first.onSelect();
              }
            }}
            placeholder={placeholder}
            className="w-full bg-transparent text-sm outline-none"
          />
          <kbd className="rounded border border-white/15 px-1.5 py-0.5 text-[10px] opacity-65">ESC</kbd>
        </div>
        <div className="max-h-80 overflow-y-auto p-1.5">
          {filtered.length === 0 ? (
            <div className="px-4 py-6 text-center text-xs opacity-60">No matching results.</div>
          ) : (
            filtered.map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setQuery("");
                  onClose();
                  item.onSelect();
                }}
                className="flex w-full items-center justify-between gap-2 rounded-xl px-3 py-2.5 text-left text-sm transition-colors hover:bg-white/10"
              >
                <div>
                  <div className="font-semibold">{item.title}</div>
                  {item.subtitle || item.group ? (
                    <div className="text-xs opacity-60">
                      {item.group ? `${item.group} · ` : ""}
                      {item.subtitle ?? ""}
                    </div>
                  ) : null}
                </div>
                {item.shortcut ? (
                  <kbd className="rounded border border-white/15 px-1.5 py-0.5 text-[10px] opacity-65">{item.shortcut}</kbd>
                ) : null}
              </button>
            ))
          )}
        </div>
      </div>
    </div>
  );
}
