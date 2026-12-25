import type { ReactNode } from "react";
import { AnimatePresence, motion } from "framer-motion";
import { ChevronDown, Disc3, Pause, Play, SkipBack, SkipForward } from "lucide-react";

export interface ImmersivePlayerSheetProps {
  open: boolean;
  onClose: () => void;
  title: string;
  subtitle?: string;
  badge?: string;
  artwork?: string;
  isPlaying: boolean;
  isLive?: boolean;
  positionSec: number;
  durationSec: number;
  onSeek?: (sec: number) => void;
  onTogglePlayPause: () => void;
  onPrevious?: () => void;
  onNext?: () => void;
  headerActions?: ReactNode;
  transportExtras?: ReactNode;
  backdrop?: ReactNode;
  sidePanel?: ReactNode;
  className?: string;
}

const SHEET_SPRING = { type: "spring" as const, stiffness: 260, damping: 28, mass: 0.9 };

function fmtTime(sec: number): string {
  if (!Number.isFinite(sec) || sec <= 0) return "0:00";
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${String(s).padStart(2, "0")}`;
}

/**
 * Full-screen Apple Music Liquid Glass / Revera Immersive player sheet.
 * Spring-animated entrance, dynamic artwork scale on play/pause, tabular scrub bar, and responsive side panel.
 */
export function ImmersivePlayerSheet({
  open,
  onClose,
  title,
  subtitle,
  badge,
  artwork,
  isPlaying,
  isLive = false,
  positionSec,
  durationSec,
  onSeek,
  onTogglePlayPause,
  onPrevious,
  onNext,
  headerActions,
  transportExtras,
  backdrop,
  sidePanel,
  className = "",
}: ImmersivePlayerSheetProps) {
  const safeDur = Math.max(1, Number.isFinite(durationSec) ? durationSec : 1);
  const safePos = Math.max(0, Math.min(Number.isFinite(positionSec) ? positionSec : 0, safeDur));

  return (
    <AnimatePresence>
      {open && (
        <motion.div
          role="dialog"
          aria-modal="true"
          aria-label={title}
          initial={{ y: "100%", opacity: 0.85 }}
          animate={{ y: 0, opacity: 1 }}
          exit={{ y: "100%", opacity: 0.7 }}
          transition={SHEET_SPRING}
          className={`fixed inset-0 z-50 flex flex-col overflow-hidden bg-[var(--faserf-bg)] text-[var(--faserf-text)] ${className}`}
        >
          {backdrop}

          <header
            style={{ paddingTop: "max(0.75rem, env(safe-area-inset-top, 0px))" }}
            className="relative z-10 flex shrink-0 items-center justify-between gap-3 px-4 pb-3"
          >
            <button
              type="button"
              onClick={onClose}
              aria-label="Close player"
              className="inline-flex min-h-[44px] items-center gap-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 text-sm font-medium text-[var(--faserf-text)] backdrop-blur-xl transition hover:bg-[var(--faserf-glass-surface-3)]"
            >
              <ChevronDown className="h-5 w-5" />
              <span className="hidden sm:inline">Close</span>
            </button>
            <div className="h-1.5 w-11 rounded-full bg-[var(--faserf-text-muted)]/35 sm:hidden" aria-hidden="true" />
            <div className="flex items-center gap-2">{headerActions}</div>
          </header>

          <div
            style={{ paddingBottom: "max(1.5rem, env(safe-area-inset-bottom, 0px))" }}
            className={`relative z-10 mx-auto grid w-full max-w-6xl flex-1 gap-6 overflow-y-auto px-5 pt-2 ${
              sidePanel ? "lg:grid-cols-[minmax(0,1fr)_minmax(0,1.05fr)] lg:items-center lg:gap-10" : "place-items-center"
            }`}
          >
            <div className="mx-auto flex w-full max-w-md flex-col items-center gap-6">
              <motion.div
                animate={{ scale: isPlaying ? 1 : 0.91 }}
                transition={{ type: "spring", stiffness: 220, damping: 22 }}
                className="relative aspect-square w-full max-w-[340px] overflow-hidden rounded-3xl bg-[var(--faserf-glass-surface-2)] shadow-[0_28px_72px_rgba(0,0,0,0.48)] sm:max-w-[380px]"
              >
                {artwork ? (
                  <img src={artwork} alt={title} className="h-full w-full object-cover" />
                ) : (
                  <div className="grid h-full w-full place-items-center bg-gradient-to-br from-[color-mix(in_oklch,var(--faserf-accent,var(--faserf-media-accent-fallback))_30%,var(--faserf-surface-2))] to-[var(--faserf-bg)]">
                    <Disc3 className="h-24 w-24 text-[var(--faserf-accent,var(--faserf-media-accent-fallback))]/80" />
                  </div>
                )}
              </motion.div>

              <div className="w-full text-center lg:text-left">
                <h2 className="truncate text-2xl font-bold tracking-tight sm:text-3xl">{title}</h2>
                {subtitle && <p className="mt-0.5 truncate text-base text-[var(--faserf-text-muted)]">{subtitle}</p>}
                {badge && (
                  <span className="mt-2 inline-flex items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-2.5 py-0.5 text-[11px] font-semibold tracking-wide text-[var(--faserf-text-muted)] backdrop-blur-md">
                    {badge}
                  </span>
                )}
              </div>

              {!isLive && (
                <div className="w-full space-y-1.5">
                  <input
                    aria-label="Immersive seek"
                    type="range"
                    min={0}
                    max={safeDur}
                    step={0.5}
                    value={safePos}
                    onChange={(e) => onSeek?.(Number(e.target.value))}
                    className="h-1.5 w-full cursor-pointer appearance-none rounded-full bg-[var(--faserf-glass-surface-2)] accent-[var(--faserf-accent,var(--faserf-media-accent-fallback))]"
                  />
                  <div className="faserf-num flex justify-between text-xs font-medium text-[var(--faserf-text-muted)]">
                    <span>{fmtTime(safePos)}</span>
                    <span>-{fmtTime(Math.max(0, safeDur - safePos))}</span>
                  </div>
                </div>
              )}

              <div className="flex w-full items-center justify-center gap-5 sm:gap-7">
                {onPrevious && (
                  <button
                    type="button"
                    onClick={onPrevious}
                    aria-label="Previous"
                    className="grid min-h-[48px] min-w-[48px] place-items-center rounded-full text-[var(--faserf-text)] transition hover:bg-[var(--faserf-glass-surface-2)] active:scale-90"
                  >
                    <SkipBack className="h-7 w-7" fill="currentColor" />
                  </button>
                )}
                <button
                  type="button"
                  onClick={onTogglePlayPause}
                  aria-label={isPlaying ? "Pause" : "Play"}
                  className="grid h-[72px] w-[72px] place-items-center rounded-full bg-[var(--faserf-accent,var(--faserf-media-accent-fallback))] text-white shadow-[0_14px_38px_color-mix(in_oklch,var(--faserf-accent,var(--faserf-media-accent-fallback))_48%,transparent)] transition hover:brightness-110 active:scale-92"
                >
                  {isPlaying ? <Pause className="h-8 w-8" fill="currentColor" /> : <Play className="h-8 w-8 translate-x-[2px]" fill="currentColor" />}
                </button>
                {onNext && (
                  <button
                    type="button"
                    onClick={onNext}
                    aria-label="Next"
                    className="grid min-h-[48px] min-w-[48px] place-items-center rounded-full text-[var(--faserf-text)] transition hover:bg-[var(--faserf-glass-surface-2)] active:scale-90"
                  >
                    <SkipForward className="h-7 w-7" fill="currentColor" />
                  </button>
                )}
              </div>

              {transportExtras && <div className="flex w-full flex-wrap items-center justify-center gap-2">{transportExtras}</div>}
            </div>

            {sidePanel && (
              <div className="flex min-h-[340px] flex-col overflow-hidden rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] backdrop-blur-2xl lg:h-[min(74dvh,680px)]">
                {sidePanel}
              </div>
            )}
          </div>
        </motion.div>
      )}
    </AnimatePresence>
  );
}
