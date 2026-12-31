import { useEffect, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent, type PointerEvent, type ReactNode } from "react";
import { Maximize, Minus, Plus } from "lucide-react";
import { cn } from "@/lib/utils";
import { fit, fromPixels, rounded, samePlace, toPixels, zoomed, type Place, type View } from "../logic/geo";
import { namedAround } from "../logic/names";
import { focusRing } from "../app/components";

/** Pixels inside the map, from its top left corner. */
export type At = (p: Place) => [number, number];

interface CityMapProps {
  /** What it shows, in words. */
  label: string;
  start: Place;
  /** How much of the city is seen at the start, in metres across the shorter side. */
  across?: number;
  /** Never closer than that by itself, also with `places` to show. */
  wide?: boolean;
  /** Shown together whenever `fitKey` changes, if there is one. */
  places?: Place[];
  fitKey?: string;
  /** What lies there keeps the names away. */
  pins?: Place[];
  /** A place was chosen, by a click, a name or the keyboard. */
  onPick?: (p: Place) => void;
  onView?: (view: View, width: number, height: number) => void;
  className?: string;
  children?: (at: At) => ReactNode;
}

const DRAG = 6;
/** Beyond this many metres a pixel, names would lie on each other. */
const NO_NAMES = 60;

/** The city, drawn in chalk on asphalt: names, a cross every so many kilometres, and whatever a screen puts on it. No streets. */
export function CityMap({ label, start, across = 9_000, wide = false, places = [], fitKey = "", pins = [], onPick, onView, className, children }: CityMapProps) {
  const box = useRef<HTMLDivElement>(null);
  const [{ width, height }, setSize] = useState({ width: 0, height: 0 });
  const [moved, setMoved] = useState<{ key: string; view: View } | null>(null);
  useLayoutEffect(() => {
    const watcher = new ResizeObserver(([entry]) => setSize({ width: Math.round(entry.contentRect.width), height: Math.round(entry.contentRect.height) }));
    watcher.observe(box.current!);
    return () => watcher.disconnect();
  }, []);

  const key = `${fitKey}@${start.lat},${start.lng}`;
  const fitted = useMemo<View>(() => {
    const metresPerPixel = zoomed(across / Math.max(200, Math.min(width, height)));
    if (!fitKey || places.length === 0 || width === 0) return { centre: start, metresPerPixel };
    const all = fit(places, width, height);
    return wide ? { ...all, metresPerPixel: Math.max(all.metresPerPixel, metresPerPixel) } : all;
    // eslint-disable-next-line react-hooks/exhaustive-deps -- once per key and size: what moves on the map doesn't move the map
  }, [key, width, height, across, wide]);
  const view = moved?.key === key ? moved.view : fitted;
  const latest = useRef({ view, width, height, key });
  latest.current = { view, width, height, key };
  const move = (next: View) => setMoved({ key: latest.current.key, view: next });

  const seen = `${view.centre.lat} ${view.centre.lng} ${view.metresPerPixel} ${width} ${height}`;
  const report = useRef(onView);
  report.current = onView;
  useEffect(() => {
    if (width > 0) report.current?.(latest.current.view, width, height);
  }, [seen, width, height]);

  const at: At = (p) => {
    const [x, y] = toPixels(view, p);
    return [x + width / 2, y + height / 2];
  };
  const placeAt = (x: number, y: number) => fromPixels(latest.current.view, x - latest.current.width / 2, y - latest.current.height / 2);
  /** What is under this point stays there. */
  const zoom = (factor: number, x = width / 2, y = height / 2) => {
    const { view: v, width: w, height: h } = latest.current;
    const metresPerPixel = zoomed(v.metresPerPixel * factor);
    const under = placeAt(x, y);
    const [nx, ny] = toPixels({ centre: v.centre, metresPerPixel }, under);
    move({ centre: fromPixels({ centre: v.centre, metresPerPixel }, nx - (x - w / 2), ny - (y - h / 2)), metresPerPixel });
  };
  const pan = (dx: number, dy: number) => {
    const { view: v } = latest.current;
    move({ ...v, centre: fromPixels(v, -dx, -dy) });
  };

  // Fingers and mice. A click that moved is a drag.
  const fingers = useRef(new Map<number, [number, number]>());
  const travelled = useRef(0);
  const inBox = (e: { clientX: number; clientY: number }): [number, number] => {
    const r = box.current!.getBoundingClientRect();
    return [e.clientX - r.left, e.clientY - r.top];
  };
  const down = (e: PointerEvent) => {
    if (fingers.current.size === 0) travelled.current = 0;
    fingers.current.set(e.pointerId, inBox(e));
  };
  const moving = (e: PointerEvent) => {
    const before = fingers.current.get(e.pointerId);
    if (!before) return;
    const now = inBox(e);
    travelled.current += Math.hypot(now[0] - before[0], now[1] - before[1]);
    if (travelled.current < DRAG) return;
    if (!box.current!.hasPointerCapture(e.pointerId)) box.current!.setPointerCapture(e.pointerId);
    const other = [...fingers.current].find(([id]) => id !== e.pointerId)?.[1];
    fingers.current.set(e.pointerId, now);
    if (other) zoom(Math.hypot(before[0] - other[0], before[1] - other[1]) / Math.max(1, Math.hypot(now[0] - other[0], now[1] - other[1])), (now[0] + other[0]) / 2, (now[1] + other[1]) / 2);
    else pan(now[0] - before[0], now[1] - before[1]);
  };
  const up = (e: PointerEvent) => void fingers.current.delete(e.pointerId);

  useEffect(() => {
    const el = box.current!;
    const wheel = (e: WheelEvent) => {
      e.preventDefault();
      zoom(Math.exp(Math.min(120, Math.max(-120, e.deltaY)) / 300), ...inBox(e));
    };
    el.addEventListener("wheel", wheel, { passive: false });
    return () => el.removeEventListener("wheel", wheel);
  });

  const keys = (e: KeyboardEvent) => {
    if (e.target !== box.current) return;
    const step = 60;
    const act: Record<string, () => void> = { ArrowLeft: () => pan(step, 0), ArrowRight: () => pan(-step, 0), ArrowUp: () => pan(0, step), ArrowDown: () => pan(0, -step), "+": () => zoom(0.7), "=": () => zoom(0.7), "-": () => zoom(1.4), Enter: () => onPick?.(rounded(view.centre)) };
    if (!act[e.key]) return;
    e.preventDefault();
    act[e.key]();
  };

  const names = useMemo(() => (width > 0 && view.metresPerPixel <= NO_NAMES ? shownNames(view, width, height, pins) : []), [seen, JSON.stringify(pins)]); // eslint-disable-line react-hooks/exhaustive-deps
  const grid = useMemo(() => crosses(view, width, height), [seen]); // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div className={cn("relative isolate overflow-hidden bg-asphalt text-chalk", className)}>
      <div ref={box} data-testid="map" data-centre={`${view.centre.lat},${view.centre.lng}`} role="group" tabIndex={0} aria-label={`Map. ${label} The arrow keys move it, plus and minus zoom${onPick ? ", Enter chooses its middle" : ""}.`}
        className={cn(focusRing, "peer absolute inset-0 touch-none focus-visible:-outline-offset-3 focus-visible:outline-paint", onPick ? "cursor-crosshair" : "cursor-grab")}
        onPointerDown={down} onPointerMove={moving} onPointerUp={up} onPointerCancel={up} onLostPointerCapture={up} onKeyDown={keys}
        onClick={(e) => travelled.current < DRAG && onPick?.(rounded(placeAt(...inBox(e))))}>
        <svg width={width} height={height} className="absolute inset-0 select-none">
          <path d={grid.path} stroke="var(--chalk-faint)" strokeWidth="1.5" fill="none" />
          {names.map(({ name, place, x, y }) => (
            <g key={name} {...(onPick && {
              role: "button", tabIndex: 0, "aria-label": `Choose ${name}`, className: "map-name cursor-pointer outline-none",
              onClick: (e: React.MouseEvent) => {
                e.stopPropagation();
                if (travelled.current < DRAG) onPick(place);
              },
              onKeyDown: (e: KeyboardEvent) => (e.key === "Enter" || e.key === " ") && (e.preventDefault(), onPick(place)),
            })}>
              <rect x={x - 12} y={y - 13} width={nameWidth(name) + 18} height={26} rx="3" fill="none" />
              {/* Only its point is the place: a click on the word is a click on the map under it. */}
              <circle cx={x} cy={y} r="12" fill="transparent" />
              <circle cx={x} cy={y} r="2.5" className="point" fill="var(--chalk-soft)" />
              <text pointerEvents="none" x={x + 8} y={y + 4.5} className="font-sign" fontSize="14" fill="var(--chalk-soft)">{name}</text>
            </g>
          ))}
          {width > 0 && children?.(at)}
        </svg>
      </div>
      {onPick && <svg aria-hidden className="pointer-events-none absolute top-1/2 left-1/2 hidden size-8 -translate-1/2 peer-focus-visible:block" viewBox="0 0 32 32"><path d="M16 2v10M16 20v10M2 16h10M20 16h10" stroke="var(--paint)" strokeWidth="2.5" /></svg>}
      <div aria-hidden className="pointer-events-none absolute bottom-2 left-3 text-xs text-chalk">
        <span className="tabular-nums">{grid.kilometres} km</span>
        <div className="mt-0.5 h-1 bg-chalk" style={{ width: grid.pixels }} />
      </div>
      <div className="absolute top-2 right-2 flex flex-col gap-1">
        <MapButton name="Zoom in" onClick={() => zoom(0.6)}><Plus className="size-5" aria-hidden /></MapButton>
        <MapButton name="Zoom out" onClick={() => zoom(1 / 0.6)}><Minus className="size-5" aria-hidden /></MapButton>
        {moved?.key === key && !samePlace(moved.view.centre, fitted.centre) && <MapButton name="Back to where it was" onClick={() => setMoved(null)}><Maximize className="size-4" aria-hidden /></MapButton>}
      </div>
    </div>
  );
}

const MapButton = ({ name, onClick, children }: { name: string; onClick: () => void; children: ReactNode }) => (
  <button type="button" aria-label={name} title={name} onClick={onClick} className={cn(focusRing, "flex size-9 cursor-pointer items-center justify-center rounded border border-chalk-soft bg-asphalt text-chalk hover:bg-chalk hover:text-asphalt focus-visible:outline-paint")}>{children}</button>
);

const nameWidth = (name: string) => name.length * 7.4;

/** The most important names first, and none on top of another. */
function shownNames(view: View, width: number, height: number, pins: Place[]) {
  const reach = Math.min(18, Math.ceil(((Math.max(width, height) / 2) * view.metresPerPixel) / 2_200) + 1);
  const taken: { x: number; y: number; w: number }[] = pins.map((p) => toPixels(view, p)).map(([x, y]) => ({ x: x + width / 2 - 44, y: y + height / 2, w: 88 }));
  taken.push({ x: 0, y: height - 14, w: 170 }); // the scale
  const shown: { name: string; place: Place; x: number; y: number }[] = [];
  for (const { name, place } of namedAround(view.centre, reach)) {
    const [px, py] = toPixels(view, place);
    const [x, y, w] = [px + width / 2, py + height / 2, nameWidth(name) + 24];
    if (x < 8 || y < 14 || x + w > width - 4 || y > height - 14) continue;
    if (taken.some((t) => x < t.x + t.w && t.x < x + w && Math.abs(t.y - y) < 40)) continue;
    taken.push({ x, y, w });
    shown.push({ name, place, x, y });
    if (shown.length >= 24) break;
  }
  return shown;
}

/** A cross every 1, 2, 5, … km, fixed to the ground. */
function crosses(view: View, width: number, height: number) {
  const kilometres = [0.2, 0.5, 1, 2, 5, 10, 20, 50].find((km) => (km * 1000) / view.metresPerPixel >= 64) ?? 100;
  const north = kilometres / 111.226;
  // The width of a degree changes with the latitude: taken in whole degrees, the crosses stay where they are when the map moves.
  const east = north / Math.max(0.05, Math.cos((Math.round(view.centre.lat) * Math.PI) / 180));
  const [topLeft, bottomRight] = [fromPixels(view, -width / 2, -height / 2), fromPixels(view, width / 2, height / 2)];
  const [across, down] = [Math.ceil((width * view.metresPerPixel) / (kilometres * 1000)) + 1, Math.ceil((topLeft.lat - bottomRight.lat) / north) + 1];
  const [x0, y0] = [Math.floor(topLeft.lng / east), Math.floor(bottomRight.lat / north)];
  let path = "";
  if (width > 0) for (let i = 0; i <= across; i++) for (let j = 0; j <= down; j++) {
    const [x, y] = toPixels(view, { lat: (y0 + j) * north, lng: (x0 + i) * east }).map(Math.round);
    path += `M${x + width / 2 - 4} ${y + height / 2}h8M${x + width / 2} ${y + height / 2 - 4}v8`;
  }
  return { path, kilometres, pixels: (kilometres * 1000) / view.metresPerPixel };
}
