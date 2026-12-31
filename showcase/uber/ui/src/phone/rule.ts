import { metresBetween, type Place } from "../logic/geo.ts";

// contracts/phone.md, "Pings": when a phone says where it is. Vectors: contracts/vectors/pings.json.

export const PING = { metres: 100, heartbeatMs: 20_000, againMs: 2_000, deadlineMs: 2_000, notFoundMs: 10_000 };
/** A millimetre: what adding up great circles gets wrong. */
const NOISE = 0.001;

export class PingRule {
  /** The last ping that was taken. */
  private taken: { place: Place; sentAt: number } | null = null;
  private lookedAt: Place | null = null;
  /** When the first of the pings was sent that weren't taken since. */
  private troubleSince: number | null = null;

  /** One look, once a second. Is a ping due? Not asked while one is still to be repeated. */
  look(here: Place, now: number): boolean {
    const step = this.lookedAt ? metresBetween(this.lookedAt, here) : 0;
    this.lookedAt = here;
    if (!this.taken) return true;
    return metresBetween(this.taken.place, here) + step > PING.metres + NOISE || now - this.taken.sentAt >= PING.heartbeatMs;
  }

  heard(place: Place, sentAt: number) {
    this.taken = { place, sentAt };
    this.troubleSince = null;
  }

  notHeard(sentAt: number) {
    this.troubleSince ??= sentAt;
  }

  /** A parked driver is silent for 20 s and all is well: only pings that weren't taken count. */
  notFound(now: number): boolean {
    return this.troubleSince !== null && now - this.troubleSince >= PING.notFoundMs;
  }
}
