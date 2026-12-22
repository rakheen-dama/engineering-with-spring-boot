// A route on a flat piece of paper: no map, north is up, and every metre as long as the next.

export interface Line { lat: ArrayLike<number>; lon: ArrayLike<number> }
export interface Sheet {
  /** To pixels, from degrees. */
  x: (lon: number) => number;
  y: (lat: number) => number;
  metresPerPixel: number;
}

const METRES_PER_DEGREE = 111_195;
/** Somebody who hasn't moved yet isn't drawn as if a metre were a mile. */
const LEAST_METRES = 120;

/** Longitudes on both sides of the date line lie next to each other, seen from `from`. */
const near = (lon: number, from: number) => (lon - from > 180 ? lon - 360 : lon - from < -180 ? lon + 360 : lon);

/** The largest scale at which all of the line fits, in the middle. Null: there is nothing to fit. */
export function fit({ lat, lon }: Line, width: number, height: number, padding: number): Sheet | null {
  if (!lat.length || width <= 2 * padding || height <= 2 * padding) return null;
  const from = lon[0];
  let [south, north, west, east] = [lat[0], lat[0], from, from];
  for (let i = 1; i < lat.length; i++) {
    const l = near(lon[i], from);
    if (lat[i] < south) south = lat[i];
    if (lat[i] > north) north = lat[i];
    if (l < west) west = l;
    if (l > east) east = l;
  }
  const [midLat, midLon] = [(south + north) / 2, (west + east) / 2];
  const eastWest = METRES_PER_DEGREE * Math.max(0.01, Math.cos((midLat * Math.PI) / 180));
  const metresPerPixel = Math.max(((east - west) * eastWest) / (width - 2 * padding), ((north - south) * METRES_PER_DEGREE) / (height - 2 * padding), LEAST_METRES / (Math.min(width, height) - 2 * padding));
  return { x: (l) => width / 2 + ((near(l, from) - midLon) * eastWest) / metresPerPixel, y: (l) => height / 2 - ((l - midLat) * METRES_PER_DEGREE) / metresPerPixel, metresPerPixel };
}

/** Strokes for a canvas. Points closer than most of a pixel to the last one drawn are left out, so 50,000 points cost what can be seen. */
export function trace({ lat, lon }: Line, breaks: number[], { x, y }: Sheet, to: { moveTo(x: number, y: number): void; lineTo(x: number, y: number): void }): number {
  let drawn = 0;
  let [lastX, lastY] = [NaN, NaN];
  let nextBreak = 0;
  for (let i = 0; i < lat.length; i++) {
    const begins = i === 0 || breaks[nextBreak] === i;
    if (begins && i > 0) nextBreak++;
    const [px, py] = [x(lon[i]), y(lat[i])];
    const ends = i === lat.length - 1 || breaks[nextBreak] === i + 1;
    if (!begins && !ends && Math.abs(px - lastX) + Math.abs(py - lastY) < 0.8) continue;
    if (begins) to.moveTo(px, py);
    else to.lineTo(px, py);
    [lastX, lastY] = [px, py];
    drawn++;
  }
  return drawn;
}

/** The positions at which a new part begins: the route is cut where it was paused. */
export function breaksOf(at: ArrayLike<number>, states: { state: string; at: string }[]): number[] {
  const breaks: number[] = [];
  for (const s of states.slice(1)) {
    if (s.state !== "STARTED") continue;
    const ms = Date.parse(s.at);
    let [low, high] = [0, at.length];
    while (low < high) {
      const mid = (low + high) >> 1;
      if (at[mid] < ms) low = mid + 1;
      else high = mid;
    }
    if (low > 0 && low < at.length && breaks.at(-1) !== low) breaks.push(low);
  }
  return breaks;
}

/** A round number of metres about as long as `pixels`, for the scale: 1, 2 or 5 and zeros. */
export function roundMetres(metresPerPixel: number, pixels: number): number {
  const most = metresPerPixel * pixels;
  const power = 10 ** Math.floor(Math.log10(most));
  return (most / power >= 5 ? 5 : most / power >= 2 ? 2 : 1) * power;
}
