import { useRef, useState, type KeyboardEvent } from "react";
import { cn } from "@/lib/utils";
import type { Seat, SeatState } from "./types";

// The seat map. Every state has its own colour, sign and spoken label. One seat is in the tab order at a time; the
// arrow keys move between them. A held seat can still be picked: its hold may run out any moment, and the server
// decides. A sold one can't.

const looks: Record<SeatState | "selected", { className: string; sign: string | null; label: string }> = {
  available: { className: "border-ok/50 bg-ok/10 text-ok hover:bg-ok/25", sign: null, label: "available" },
  selected: { className: "border-primary bg-primary text-primary-foreground font-bold ring-2 ring-primary/40", sign: null, label: "selected" },
  "held-by-you": { className: "border-2 border-primary bg-card text-primary font-bold", sign: "★", label: "held by you" },
  held: { className: "seat-held border-warn/60 text-warn", sign: "◷", label: "held" },
  sold: { className: "border-border bg-muted text-muted-foreground", sign: "✕", label: "sold" },
};

export function SeatLegend() {
  return (
    <ul className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground" data-testid="seat-legend">
      {(["available", "selected", "held-by-you", "held", "sold"] as const).map((state) => (
        <li key={state} className="flex items-center gap-1.5">
          <span aria-hidden className={cn("inline-flex size-5 items-center justify-center rounded border text-[10px]", looks[state].className)}>
            {looks[state].sign ?? "7"}
          </span>
          {looks[state].label}
        </li>
      ))}
    </ul>
  );
}

export function SeatGrid({ seats, selected, changed, onToggle }: { seats: Seat[]; selected: string[]; changed: Set<string>; onToggle: (seat: Seat) => void }) {
  const grid = useRef<HTMLDivElement>(null);
  const [current, setCurrent] = useState<string | null>(null);
  const rows: Seat[][] = [];
  for (const seat of seats) {
    if (seat.number === 1) rows.push([]);
    rows[rows.length - 1].push(seat);
  }
  const tabStop = current ?? seats[0]?.label;

  function move(e: KeyboardEvent, row: number, column: number) {
    const step = { ArrowUp: [-1, 0], ArrowDown: [1, 0], ArrowLeft: [0, -1], ArrowRight: [0, 1] }[e.key];
    if (!step) return;
    e.preventDefault();
    const next = rows[row + step[0]]?.[column + step[1]];
    if (!next) return;
    setCurrent(next.label);
    grid.current?.querySelector<HTMLButtonElement>(`[data-seat="${next.label}"]`)?.focus();
  }

  return (
    <div className="overflow-x-auto pb-2">
      <div className="mb-3 min-w-max rounded-md bg-muted py-1 text-center text-xs tracking-widest text-muted-foreground uppercase">stage</div>
      <div ref={grid} role="group" aria-label="Seat map; move with the arrow keys" data-testid="seat-map" className="min-w-max space-y-1">
        {rows.map((row, r) => (
          <div key={row[0].row} className="flex items-center gap-1" data-testid="seat-row">
            <span className="w-7 text-right font-mono text-xs text-muted-foreground" aria-hidden>{row[0].row}</span>
            {row.map((seat, c) => {
              const picked = selected.includes(seat.label);
              const look = looks[picked ? "selected" : seat.state];
              return (
                <button
                  key={seat.label}
                  type="button"
                  data-testid={`seat-${seat.label}`}
                  data-seat={seat.label}
                  data-state={seat.state}
                  aria-label={`${seat.label}, ${looks[seat.state].label}`}
                  aria-pressed={picked}
                  aria-disabled={seat.state === "sold" || seat.state === "held-by-you"}
                  title={`${seat.label}: ${looks[seat.state].label}`}
                  tabIndex={seat.label === tabStop ? 0 : -1}
                  onFocus={() => setCurrent(seat.label)}
                  onKeyDown={(e) => move(e, r, c)}
                  onClick={() => onToggle(seat)}
                  className={cn(
                    "flex size-7 items-center justify-center rounded border font-mono text-[11px] focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-ring aria-disabled:cursor-not-allowed",
                    look.className,
                    changed.has(seat.label) && "flash",
                  )}
                >
                  {look.sign ?? seat.number}
                </button>
              );
            })}
          </div>
        ))}
      </div>
    </div>
  );
}
