import { eastward, heading, metresBetween, rounded, type Place } from "./geo.ts";

// The map is drawn, so its places are made up: about one in every square of 0.025°, the same for everybody. A name says
// more than two numbers. No two within 40 km have the same one.

const FIRST = ["Kiln", "Salt", "Copper", "Heron", "Quarry", "Mill", "Orchard", "Lantern", "Tram", "Fig", "Slate", "Weir", "Foundry", "Aloe", "Chapel", "Ferry", "Marula", "Granite", "Rook", "Depot", "Thorn", "Signal", "Cinder"];
const SECOND = ["Row", "Market", "Cross", "Steps", "Yard", "Hill", "Gate", "Green", "Corner", "Bridge", "Park", "Station", "Arches", "Field", "Lane", "Square", "Point", "Wharf", "Rise"];
const CELL = 0.025;

export interface Named { name: string; place: Place; /** 0 is the most important: shown first when there is little room. */ rank: number }

function scattered(x: number, y: number, salt: number): number {
  let h = Math.imul(x, 374761393) ^ Math.imul(y, 668265263) ^ Math.imul(salt, 1274126177);
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  return ((h ^ (h >>> 16)) >>> 0) / 2 ** 32;
}
const modulo = (n: number, m: number) => ((n % m) + m) % m;

function inCell(x: number, y: number): Named {
  // 23 and 19 have no divisor in common, so each of the 437 numbers is another pair of words; a number comes back 20 squares away.
  const n = modulo(x + 21 * y, FIRST.length * SECOND.length);
  return {
    name: `${FIRST[n % FIRST.length]} ${SECOND[n % SECOND.length]}`,
    place: rounded({ lat: (y + 0.2 + 0.6 * scattered(x, y, 1)) * CELL, lng: (x + 0.2 + 0.6 * scattered(x, y, 2)) * CELL }),
    rank: scattered(x, y, 3),
  };
}

const cells = (p: Place) => [Math.floor(p.lng / CELL), Math.floor(p.lat / CELL)];

/** Everything with a name around here, `reach` squares each way. */
export function namedAround(centre: Place, reach: number): Named[] {
  const [cx, cy] = cells(centre);
  const found: Named[] = [];
  for (let y = cy - reach; y <= cy + reach; y++) for (let x = cx - reach; x <= cx + reach; x++) if (Math.abs((y + 0.5) * CELL) < 85 && Math.abs((x + 0.5) * CELL) < 180) found.push(inCell(x, y));
  return found.sort((a, b) => a.rank - b.rank);
}

const WINDS = ["north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"];

/** "Kiln Row", or "600 m north of Kiln Row". */
export function whereabouts(p: Place): string {
  let best: Named | null = null;
  let metres = Infinity;
  for (const n of namedAround(p, 1)) {
    const m = metresBetween(p, n.place);
    if (m < metres) [best, metres] = [n, m];
  }
  if (!best) return `${rounded(p).lat}, ${rounded(p).lng}`;
  if (metres < 120) return best.name;
  return `${distance(metres)} ${WINDS[modulo(Math.round(heading(best.place, p) / 45), 8)]} of ${best.name}`;
}

/** A name somebody typed: the nearest place that is called so. */
export function calledSo(text: string, near: Place): Place | null {
  const wanted = text.trim().toLowerCase();
  const [found] = namedAround(near, 9).filter((n) => n.name.toLowerCase() === wanted).sort((a, b) => metresBetween(near, a.place) - metresBetween(near, b.place));
  return found && Math.abs(eastward(near.lng, found.place.lng)) < 1 ? found.place : null;
}

export function distance(metres: number): string {
  if (metres < 995) return `${Math.round(metres / 10) * 10} m`;
  return `${(metres / 1000).toFixed(metres < 9950 ? 1 : 0)} km`;
}
