import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { cn } from "@/lib/utils";
import { fit, roundMetres, trace, type Line, type Sheet as Scale } from "../logic/geometry";

/** Changes with the theme: a canvas doesn't see the page's colours change. */
export function useTheme(): string {
  const [theme, setTheme] = useState(() => document.documentElement.dataset.theme ?? "light");
  useEffect(() => {
    const watcher = new MutationObserver(() => setTheme(document.documentElement.dataset.theme ?? "light"));
    watcher.observe(document.documentElement, { attributeFilter: ["data-theme"] });
    return () => watcher.disconnect();
  }, []);
  return theme;
}

interface SheetProps {
  line: Line;
  /** Changes whenever `line` does, which is added to in place. */
  version: unknown;
  /** Where a new part begins. */
  breaks?: number[];
  /** A CSS colour, or a variable. */
  paint: string;
  /** With squares and a scale; without: just the line, for a list. */
  plain?: boolean;
  /** Mark its end: somebody is there now. */
  head?: boolean;
  label: string;
  className?: string;
  children?: (scale: Scale | null) => React.ReactNode;
  kind?: "full" | "outline";
  testId?: string;
}

/** A route, painted on an empty sheet: there is no map behind it, so squares of a round size say how far it is. */
export function Sheet({ line, version, breaks = NONE, paint, plain = false, head = false, label, className, children, kind, testId }: SheetProps) {
  const box = useRef<HTMLDivElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const [size, setSize] = useState({ width: 0, height: 0 });
  const theme = useTheme();
  useLayoutEffect(() => {
    const watcher = new ResizeObserver(([entry]) => setSize({ width: Math.round(entry.contentRect.width), height: Math.round(entry.contentRect.height) }));
    watcher.observe(box.current!);
    return () => watcher.disconnect();
  }, []);
  const { width, height } = size;
  // eslint-disable-next-line react-hooks/exhaustive-deps -- `version` stands for what is in `line`
  const scale = useMemo(() => fit(line, width, height, plain ? 6 : 34), [line, version, width, height, plain]);
  const square = scale && !plain ? roundMetres(scale.metresPerPixel, Math.min(width, 480) / 3.5) : null;

  useLayoutEffect(() => {
    const c = canvas.current!;
    const ratio = Math.min(window.devicePixelRatio || 1, 3);
    c.width = width * ratio;
    c.height = height * ratio;
    const g = c.getContext("2d");
    if (!g || !scale) return;
    const style = getComputedStyle(c);
    const colour = (value: string) => (value.startsWith("var(") ? style.getPropertyValue(value.slice(4, -1)).trim() : value);
    g.scale(ratio, ratio);
    if (square) {
      const step = square / scale.metresPerPixel;
      g.beginPath();
      for (let x = (width / 2) % step; x < width; x += step) g.moveTo(Math.round(x) + 0.5, 0), g.lineTo(Math.round(x) + 0.5, height);
      for (let y = (height / 2) % step; y < height; y += step) g.moveTo(0, Math.round(y) + 0.5), g.lineTo(width, Math.round(y) + 0.5);
      g.strokeStyle = colour("var(--squares)");
      g.stroke();
    }
    g.lineCap = g.lineJoin = "round";
    const last = line.lat.length - 1;
    if (last < 0) return;
    if (breaks.length) {
      // What lies between two parts wasn't recorded.
      g.beginPath();
      for (const b of breaks) g.moveTo(scale.x(line.lon[b - 1]), scale.y(line.lat[b - 1])), g.lineTo(scale.x(line.lon[b]), scale.y(line.lat[b]));
      g.setLineDash([2, 6]);
      g.lineWidth = 2;
      g.strokeStyle = colour("var(--text-muted)");
      g.stroke();
      g.setLineDash([]);
    }
    g.beginPath();
    trace(line, breaks, scale, g);
    g.lineWidth = plain ? 3 : 5;
    g.strokeStyle = colour(paint);
    g.stroke();
    if (plain) return;
    g.beginPath();
    g.arc(scale.x(line.lon[0]), scale.y(line.lat[0]), 6, 0, 2 * Math.PI);
    g.fillStyle = colour("var(--surface)");
    g.lineWidth = 3;
    g.fill();
    g.stroke();
    if (!head) return;
    g.beginPath();
    g.arc(scale.x(line.lon[last]), scale.y(line.lat[last]), 9, 0, 2 * Math.PI);
    g.fillStyle = colour(paint);
    g.strokeStyle = colour("var(--surface)");
    g.fill();
    g.stroke();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- `version` stands for what is in `line`
  }, [line, version, breaks, scale, theme, paint, plain, head]);

  return (
    <div ref={box} className={cn("relative overflow-hidden", className)} data-testid={testId} data-kind={kind} data-points={line.lat.length}>
      <canvas ref={canvas} role={label ? "img" : undefined} aria-label={label || undefined} aria-hidden={!label} className="absolute inset-0 size-full" />
      {square && (
        <span className="absolute bottom-2 left-3 text-xs text-muted-foreground tabular-nums">a square is {square >= 1000 ? `${square / 1000} km` : `${square} m`}</span>
      )}
      {children?.(scale)}
    </div>
  );
}
const NONE: number[] = [];
