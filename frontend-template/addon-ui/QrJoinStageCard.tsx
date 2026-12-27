// SPDX-License-Identifier: MIT
import { useMemo, useState } from "react";
import { encodeQrMatrix } from "./QrMatrix";

export interface QrJoinSeat {
  seatId: string;
  displayName: string;
  emoji?: string;
  role?: string;
  connected?: boolean;
}

export interface QrJoinStageCardProps {
  roomCode: string;
  joinUrl: string;
  title?: string;
  subtitle?: string;
  seats?: QrJoinSeat[];
  compact?: boolean;
  onRotateLink?: () => void;
}

/** Jackbox-style TV/Desktop QR Join stage card using FaserF semantic tokens. */
export function QrJoinStageCard({
  roomCode,
  joinUrl,
  title = "Join on Your Phone",
  subtitle = "Scan the QR code or enter the 5-character room code",
  seats = [],
  compact = false,
  onRotateLink,
}: QrJoinStageCardProps) {
  const [copied, setCopied] = useState(false);
  const matrix = useMemo(() => encodeQrMatrix(joinUrl || roomCode), [joinUrl, roomCode]);
  const quiet = 2;
  const total = matrix.length + quiet * 2;
  const px = compact ? 132 : 208;

  const copyUrl = async () => {
    try {
      await navigator.clipboard?.writeText(joinUrl);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
    }
  };

  return (
    <div
      data-couch-qr-stage="true"
      className="flex flex-wrap items-center gap-5 rounded-3xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-5 shadow-xl"
    >
      <div className="shrink-0 rounded-2xl bg-white p-2 shadow-inner">
        <svg
          width={px}
          height={px}
          viewBox={`0 0 ${total} ${total}`}
          role="img"
          aria-label={`QR code to join room ${roomCode}`}
          shapeRendering="crispEdges"
        >
          <rect width={total} height={total} fill="#ffffff" />
          {matrix.map((row, r) =>
            row.map((dark, c) =>
              dark ? (
                <rect key={`${r}-${c}`} x={c + quiet} y={r + quiet} width={1} height={1} fill="#0f172a" />
              ) : null,
            ),
          )}
        </svg>
      </div>
      <div className="min-w-[200px] flex-1 space-y-2.5">
        <div className="text-xs font-semibold uppercase tracking-widest text-[var(--faserf-accent-text,#a78bfa)]">
          {title}
        </div>
        <div className="font-mono text-4xl font-black tracking-[0.22em] text-[var(--faserf-text)]">
          {roomCode}
        </div>
        {!compact && <p className="text-xs text-[var(--faserf-text-muted)]">{subtitle}</p>}
        <div className="flex flex-wrap gap-2 pt-1">
          <button
            type="button"
            onClick={() => void copyUrl()}
            className="rounded-xl bg-[var(--faserf-accent,#7c3aed)] px-3.5 py-1.5 text-xs font-semibold text-white hover:opacity-90"
          >
            {copied ? "Copied!" : "Copy Join Link"}
          </button>
          {onRotateLink && (
            <button
              type="button"
              onClick={onRotateLink}
              className="rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 py-1.5 text-xs font-medium text-[var(--faserf-text)]"
            >
              Rotate Link
            </button>
          )}
        </div>
        {seats.length > 0 && (
          <div className="flex flex-wrap gap-1.5 pt-2">
            {seats.map((seat) => (
              <span
                key={seat.seatId}
                className="inline-flex items-center gap-1 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-2.5 py-0.5 text-xs text-[var(--faserf-text)]"
              >
                <span aria-hidden="true">{seat.emoji || "🎮"}</span>
                <span>{seat.displayName}</span>
                {seat.role === "vip_controller" && (
                  <span className="rounded bg-amber-500/20 px-1 text-[10px] font-bold text-amber-300">VIP</span>
                )}
              </span>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
