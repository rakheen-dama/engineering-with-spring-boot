/** The marker is drawn where the friend was this long ago (contracts/live.md, "Playback"). */
export const DELAY_MS = 10_000;

export interface Place { lat: number; lon: number }
interface Point extends Place { at: number }

/** Where a friend is drawn: on the straight line between the two points around a moment ten seconds ago, both of which are here by then. */
export class Playback {
  /** By time. */
  private readonly points: Point[] = [];
  /** Of the point last drawn from: what is older has been passed. */
  private passed = 0;

  receive(lat: number[], lon: number[], at: number[]) {
    for (let i = 0; i < at.length; i++) {
      const point = { lat: lat[i], lon: lon[i], at: at[i] };
      let place = this.points.length;
      while (place > 0 && this.points[place - 1].at >= point.at) place--;
      if (this.points[place]?.at === point.at) continue;
      this.points.splice(place, 0, point);
      // Older than where the marker is: it joins the line behind it, and the marker doesn't go back.
      if (this.drawn && place <= this.passed) this.passed++;
    }
  }

  private drawn = false;

  /** `now`: by the server's clock. */
  at(now: number): Place | null {
    const shown = now - DELAY_MS;
    let before = this.drawn ? this.passed : -1;
    while (before + 1 < this.points.length && this.points[before + 1].at <= shown) before++;
    if (before < 0) return null;
    this.drawn = true;
    this.passed = before;
    const from = this.points[before];
    const to = this.points[before + 1];
    if (!to || shown <= from.at) return { lat: from.lat, lon: from.lon };
    const part = (shown - from.at) / (to.at - from.at);
    return { lat: from.lat + part * (to.lat - from.lat), lon: from.lon + part * around(to.lon - from.lon) };
  }

  /** The way up to the marker, which the marker itself ends. */
  get behind(): Place[] {
    return this.drawn ? this.points.slice(0, this.passed + 1) : [];
  }

  get passedCount(): number {
    return this.drawn ? this.passed + 1 : 0;
  }

  get size(): number {
    return this.points.length;
  }
}

/** Across the date line the short way. */
const around = (degrees: number) => (degrees > 180 ? degrees - 360 : degrees < -180 ? degrees + 360 : degrees);
