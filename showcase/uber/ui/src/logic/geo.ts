export interface Place { lat: number; lng: number }

/** The one Redis uses, and with it the services (contracts/phone.md). */
const EARTH_METRES = 6_372_797.560856;
const MAX_LAT = 85.05112878;
const rad = (degrees: number) => (degrees * Math.PI) / 180;

/** Great circle. */
export function metresBetween(a: Place, b: Place): number {
  const u = Math.sin(rad(b.lat - a.lat) / 2);
  const v = Math.sin(rad(b.lng - a.lng) / 2);
  return 2 * EARTH_METRES * Math.asin(Math.min(1, Math.sqrt(u * u + Math.cos(rad(a.lat)) * Math.cos(rad(b.lat)) * v * v)));
}

/** The shorter way round, in degrees: also across the date line. */
export const eastward = (from: number, to: number) => ((((to - from + 180) % 360) + 360) % 360) - 180;
const wrapped = (lng: number) => (lng > 180 ? lng - 360 : lng < -180 ? lng + 360 : lng);

/** Straight from one place to another, `metres` far, and no further than there. */
export function towards(from: Place, to: Place, metres: number): Place {
  const whole = metresBetween(from, to);
  if (whole <= metres) return to;
  const part = metres / whole;
  return { lat: from.lat + (to.lat - from.lat) * part, lng: wrapped(from.lng + eastward(from.lng, to.lng) * part) };
}

/** Clockwise from north, on the map. */
export function heading(from: Place, to: Place): number {
  return (Math.atan2(eastward(from.lng, to.lng) * Math.cos(rad((from.lat + to.lat) / 2)), to.lat - from.lat) * 180) / Math.PI;
}

/** To about 10 cm: what goes over the wire and into an input. */
export const rounded = ({ lat, lng }: Place): Place => ({ lat: Math.round(lat * 1e6) / 1e6, lng: Math.round(lng * 1e6) / 1e6 });
export const written = (p: Place) => `${p.lat}, ${p.lng}`;
export const samePlace = (a: Place | null, b: Place | null) => a === b || (!!a && !!b && a.lat === b.lat && a.lng === b.lng);

/** "lat, lng" as typed; null if it is something else, or nowhere the services know. */
export function placeFrom(text: string | null | undefined): Place | null {
  const m = /^\s*([+-]?\d{1,2}(?:\.\d+)?)\s*[,;\s]\s*([+-]?\d{1,3}(?:\.\d+)?)\s*$/.exec((text ?? "").replaceAll("−", "-"));
  if (!m) return null;
  const place = { lat: Number(m[1]), lng: Number(m[2]) };
  return Math.abs(place.lat) <= MAX_LAT && Math.abs(place.lng) <= 180 ? place : null;
}

/** What part of the world a map shows: its middle, and how much a pixel is there. */
export interface View { centre: Place; metresPerPixel: number }
const mercator = (lat: number) => Math.log(Math.tan(Math.PI / 4 + rad(lat) / 2));

/** Pixels from the middle of the map, to the right and down. */
export function toPixels(view: View, p: Place): [number, number] {
  const scale = (EARTH_METRES * Math.cos(rad(view.centre.lat))) / view.metresPerPixel;
  return [rad(eastward(view.centre.lng, p.lng)) * scale, (mercator(view.centre.lat) - mercator(p.lat)) * scale];
}

export function fromPixels(view: View, x: number, y: number): Place {
  const scale = (EARTH_METRES * Math.cos(rad(view.centre.lat))) / view.metresPerPixel;
  const lat = ((2 * Math.atan(Math.exp(mercator(view.centre.lat) - y / scale)) - Math.PI / 2) * 180) / Math.PI;
  return { lat: Math.min(MAX_LAT, Math.max(-MAX_LAT, lat)), lng: wrapped(view.centre.lng + ((x / scale) * 180) / Math.PI) };
}

export const CLOSEST = 1.5;
export const FARTHEST = 250;
export const zoomed = (metresPerPixel: number) => Math.min(FARTHEST, Math.max(CLOSEST, metresPerPixel));

/** All of these places on a map of this size, with room around them. */
export function fit(places: Place[], width: number, height: number): View {
  const [aside, above] = [Math.min(84, width / 5), 54]; // their words, and the buttons
  const first = places[0];
  const flat = { centre: first, metresPerPixel: 1 };
  const [xs, ys] = [0, 1].map((i) => places.map((p) => toPixels(flat, p)[i]));
  const [left, right, top, bottom] = [Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)];
  const free = (n: number, room: number) => Math.max(n - 2 * room, 40);
  return {
    centre: rounded(fromPixels(flat, (left + right) / 2, (top + bottom) / 2)),
    metresPerPixel: zoomed(Math.max((right - left) / free(width, aside), (bottom - top) / free(height, above), places.length > 1 ? CLOSEST : 5)),
  };
}
