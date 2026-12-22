// live-service's memory, as contracts/live.md and vectors/live.json describe it.
import type { LiveView } from "../src/follow/follower.ts";

export interface Update { activityId: string; type: "RUN" | "RIDE"; state: LiveView["state"]; distanceMeters: number; movingSeconds: number; points: LiveView["points"] }
interface Session extends Omit<Update, "points"> { points: { score: number; seq: number; lat: number; lon: number; at: number }[]; arrivals: number; heardAt: number }

export class LiveStore {
  sessions = new Map<string, Session>();
  private arrivals = Date.now() * 1000;

  update(athleteId: string, u: Update, now = Date.now()) {
    let s = this.sessions.get(athleteId);
    if (s && u.activityId < s.activityId) return;
    if (!s || s.activityId !== u.activityId) this.sessions.set(athleteId, (s = { ...u, distanceMeters: 0, movingSeconds: 0, points: [], arrivals: ++this.arrivals, heardAt: now }));
    u.points.seq.forEach((seq, i) => {
      if (!s.points.some((p) => p.seq === seq)) s.points.push({ score: (s.arrivals = ++this.arrivals), seq, lat: u.points.lat[i], lon: u.points.lon[i], at: u.points.at[i] });
    });
    if (s.state !== "FINISHED") s.state = u.state;
    if (u.distanceMeters >= s.distanceMeters) Object.assign(s, { distanceMeters: u.distanceMeters, movingSeconds: u.movingSeconds });
    s.heardAt = now;
  }

  view(athleteId: string, activity: string | null, since: number, now = Date.now()): LiveView | null {
    const s = this.sessions.get(athleteId);
    if (!s) return null;
    const from = activity === s.activityId ? since : 0;
    const news = s.points.filter((p) => p.score > from);
    const { activityId, type, state, distanceMeters, movingSeconds } = s;
    return {
      activityId, type, state, distanceMeters, movingSeconds, next: news.at(-1)?.score ?? from, heardAt: new Date(s.heardAt).toISOString(), serverTime: new Date(now).toISOString(),
      points: { seq: news.map((p) => p.seq), lat: news.map((p) => p.lat), lon: news.map((p) => p.lon), at: news.map((p) => p.at) },
    };
  }
}
