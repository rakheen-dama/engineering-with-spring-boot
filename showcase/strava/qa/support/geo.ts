// Places, points and figures, worked out here by contracts/recording.md and not taken from the app: they are what the app is
// compared with. checks/ holds them against contracts/vectors.

export interface Place {
  lat: number;
  lon: number;
}
export interface Point extends Place {
  at: number; // ms since 1970
}
export interface Columns {
  lat: number[];
  lon: number[];
  at: number[];
}
export interface StateChange {
  state: "STARTED" | "PAUSED" | "COMPLETE";
  at: string;
}

const RADIUS = 6_371_008.8;
const radians = (degrees: number) => (degrees * Math.PI) / 180;

export const six = (degrees: number) => Math.round(degrees * 1e6) / 1e6;

export function metresBetween(a: Place, b: Place): number {
  const [north, east] = [radians(b.lat - a.lat), radians(b.lon - a.lon)];
  const h = Math.sin(north / 2) ** 2 + Math.cos(radians(a.lat)) * Math.cos(radians(b.lat)) * Math.sin(east / 2) ** 2;
  return 2 * RADIUS * Math.asin(Math.min(1, Math.sqrt(h)));
}

export const metresAlong = (places: Place[]) => places.slice(1).reduce((sum, p, i) => sum + metresBetween(places[i], p), 0);

/** Distance and time: each STARTED opens a part, up to the next change; only points of the same part are joined. */
export function figures(points: Point[], states: StateChange[], until?: string) {
  const end = Date.parse(until ?? states.at(-1)!.at);
  let [metres, moving] = [0, 0];
  states.forEach((s, i) => {
    if (s.state !== "STARTED") return;
    const [from, to] = [Date.parse(s.at), i + 1 < states.length ? Date.parse(states[i + 1].at) : end];
    moving += to - from;
    metres += metresAlong(points.filter((p) => p.at >= from && p.at <= to));
  });
  return { distanceMeters: Math.round(metres), movingSeconds: Math.floor(moving / 1000), elapsedSeconds: Math.floor((end - Date.parse(states[0].at)) / 1000) };
}

export const columns = (points: Point[]): Columns => ({ lat: points.map((p) => p.lat), lon: points.map((p) => p.lon), at: points.map((p) => p.at) });

export function points({ lat, lon, at }: Columns): Point[] {
  if (lat.length !== at.length || lon.length !== at.length) throw new Error(`columns of different lengths: ${lat.length}, ${lon.length}, ${at.length}`);
  return at.map((t, i) => ({ lat: lat[i], lon: lon[i], at: t }));
}

/** At most 64 points of a route: all, or those at floor(i × (n − 1) / 63) for i = 0 … 63 (contracts/recording.md, "The outline"). */
export const outlineOf = <P>(route: P[]): P[] => (route.length <= 64 ? route : Array.from({ length: 64 }, (_, i) => route[Math.floor((i * (route.length - 1)) / 63)]));

/** A winding way that never comes to the same place twice. The same seed gives the same way; every seed starts somewhere else, so no two rides share a place. */
export class Course {
  readonly seed: number;
  place: Place;
  private heading: number;
  private random: number;

  constructor(seed = Math.floor(Math.random() * 2 ** 31)) {
    this.seed = seed;
    this.random = seed >>> 0;
    this.place = { lat: six(54.4 + this.next() * 0.4), lon: six(-3.4 + this.next() * 0.5) };
    this.heading = this.next() * 2 * Math.PI;
  }

  /** mulberry32 */
  private next() {
    this.random = (this.random + 0x6d2b79f5) >>> 0;
    let t = this.random;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 2 ** 32;
  }

  go(metres: number): Place {
    const { lat, lon } = this.place;
    const perDegree = (RADIUS * Math.PI) / 180;
    this.place = {
      lat: six(lat + (Math.cos(this.heading) * metres) / perDegree),
      lon: six(lon + (Math.sin(this.heading) * metres) / (perDegree * Math.cos(radians(lat)))),
    };
    this.heading += (this.next() - 0.5) * 0.06; // gently: it doesn't turn round within an hour
    return this.place;
  }
}
