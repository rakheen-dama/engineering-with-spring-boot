import { useEffect, useRef, useState } from "react";
import { heading, metresBetween, samePlace, type Place } from "../logic/geo";
import type { At } from "./CityMap";

// What lies on the map. Each has a word: none is told by its colour or form alone.

/** A word on the asphalt, readable over whatever is under it. */
const Word = ({ x, y, children, anchor = "middle" }: { x: number; y: number; children: string; anchor?: "middle" | "start" }) => (
  <text x={x} y={y} textAnchor={anchor} className="font-sign" fontSize="15" fill="var(--chalk)" stroke="var(--asphalt)" strokeWidth="5" strokeLinejoin="round" paintOrder="stroke">{children}</text>
);

/** Where the ride begins: a ring. */
export function Pickup({ at, place, word = "Pickup" }: { at: At; place: Place; word?: string }) {
  const [x, y] = at(place);
  return <g data-testid="map-pickup"><circle cx={x} cy={y} r="8" fill="var(--asphalt)" stroke="var(--chalk)" strokeWidth="4" /><Word x={x} y={y - 16}>{word}</Word></g>;
}

/** Where it ends: a filled square. */
export function Destination({ at, place }: { at: At; place: Place }) {
  const [x, y] = at(place);
  return <g data-testid="map-destination"><rect x={x - 8} y={y - 8} width="16" height="16" fill="var(--chalk)" stroke="var(--asphalt)" strokeWidth="2" /><Word x={x} y={y + 25}>Destination</Word></g>;
}

/** The line in the middle of a road there isn't: straight from one to the other. */
export function Lane({ at, from, to, faint = false }: { at: At; from: Place; to: Place; faint?: boolean }) {
  const [[a, b], [c, d]] = [at(from), at(to)];
  return <path d={`M${a} ${b}L${c} ${d}`} stroke={faint ? "var(--chalk-soft)" : "var(--chalk)"} strokeWidth={faint ? 2 : 3.5} strokeDasharray={faint ? "3 9" : "14 12"} fill="none" />;
}

const still = () => window.matchMedia("(prefers-reduced-motion: reduce)").matches;

/** Glides from where it is drawn to the new place; jumps if somebody asked for less motion. */
function useGlide(to: Place, ms: number): Place {
  const [shown, setShown] = useState(to);
  const now = useRef(to);
  const { lat, lng } = to;
  useEffect(() => {
    const from = now.current;
    const target = { lat, lng };
    const put = (p: Place) => setShown((now.current = p));
    if (samePlace(from, target)) return;
    if (still() || metresBetween(from, target) > 5_000) return put(target);
    const began = performance.now();
    let frame = requestAnimationFrame(function step(t) {
      const part = Math.min(1, Math.max(0, t - began) / ms);
      put({ lat: from.lat + (target.lat - from.lat) * part, lng: from.lng + (target.lng - from.lng) * part });
      if (part < 1) frame = requestAnimationFrame(step);
    });
    return () => cancelAnimationFrame(frame);
  }, [lat, lng, ms]);
  return shown;
}

/** A car, seen from above. `data-lat` and `data-lng` say where it was last seen, not where it glides. */
export function Car({ at, place, towards, word, ms = 2000, testId = "car" }: { at: At; place: Place; towards?: Place | null; word: string; ms?: number; testId?: string }) {
  const shown = useGlide(place, ms);
  const [x, y] = at(shown);
  const turned = towards && metresBetween(shown, towards) > 3 ? heading(shown, towards) : 0;
  return (
    <g data-testid={testId} data-lat={place.lat} data-lng={place.lng}>
      <g transform={`translate(${x} ${y}) rotate(${turned})`}>
        <rect x="-8.5" y="-15" width="17" height="30" rx="5" fill="var(--paint)" stroke="var(--asphalt)" strokeWidth="2.5" />
        <path d="M-5.500 -6h11l-1.500 4h-8zM-4.500 9h9" stroke="var(--on-paint)" strokeWidth="1.500" fill="var(--on-paint)" />
      </g>
      <Word x={x} y={y + 32}>{word}</Word>
    </g>
  );
}
