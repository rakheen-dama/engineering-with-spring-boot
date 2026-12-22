import { thenFor } from "./answers.ts";
import { slice, type Recording } from "./recording.ts";
import { Pause, type Answer, type Send } from "./send.ts";
import type { ActivityType, Refusal } from "./types.ts";

export interface Measured { distanceMeters: number; movingSeconds: number }

// Saving (contracts/recording.md, "Saving"): points at their position, then "that was all". The phone's copy is the record until
// the server has answered with the activity; every request may be repeated, so a lost answer costs nothing but a repeat.

const CHUNK = 1_000;
const TRIES = 4;
const ROUNDS = 4;
const FIRST_PAUSE_MS = 500;
const AGAIN_MS = 5_000;
const DEADLINE_MS = 15_000;

export interface OnPhone {
  activityId: string;
  athleteId: string;
  type: ActivityType;
  /** `saving`: being sent, and the last request had a good answer. `waiting`: not being sent, or no good answer. */
  status: "waiting" | "saving" | "refused";
  /** Waiting its turn behind the one being sent, while the network answers. */
  queued: boolean;
  refusal: Refusal | null;
  /** Null until the recording is read. */
  figures: Measured | null;
}

export interface Saved {
  activityId: string;
  athleteId: string;
  type: ActivityType;
  distanceMeters: number;
  points: number;
  requests: number;
  /** Deleted by the athlete since: it was saved before, and is gone. */
  deleted: boolean;
  facts: { key: string; text: string }[];
}

export interface SaverDeps {
  send: Send;
  /** From the journal, when its turn comes: a phone may hold many, and one may have 50,000 points. */
  load: (activityId: string) => Promise<Recording>;
  refused: (activityId: string, refusal: Refusal) => Promise<void>;
  /** The server has it: the copy may go. */
  saved: (saved: Saved, recording: Recording) => Promise<void>;
  changed: () => void;
  random?: () => number;
}

interface Item extends Omit<OnPhone, "queued"> {
  /** The server has everything before this position, as far as this page knows. */
  from: number;
  requests: number;
}

export class Saver {
  private readonly deps: SaverDeps;
  private readonly items = new Map<string, Item>();
  private readonly pause = new Pause();
  private running = false;
  private current: Item | null = null;
  /** The last request had a good answer. */
  private signal = true;
  /** Somebody called while a round was under way: no wait after it. */
  private woken = false;

  constructor(deps: SaverDeps) {
    this.deps = deps;
  }

  get list(): OnPhone[] {
    return [...this.items.values()].map((item) => {
      const { activityId, athleteId, type, status, refusal, figures } = item;
      return { activityId, athleteId, type, status, refusal, figures, queued: status === "waiting" && this.signal && this.running && item !== this.current };
    });
  }

  /** `measured`: by the recorder that has it; else it is known once the recording is read. */
  add(about: { activityId: string; athleteId: string; type: ActivityType; refusal?: Refusal | null; measured?: Measured | null }) {
    const { activityId, athleteId, type, refusal = null, measured } = about;
    const figures = measured ? { distanceMeters: measured.distanceMeters, movingSeconds: measured.movingSeconds } : null;
    // Idle, it is sent at once; else it waits its turn.
    const status = refusal ? "refused" : this.signal && !this.running ? "saving" : "waiting";
    this.items.set(activityId, { activityId, athleteId, type, refusal, figures, status, from: 0, requests: 0 });
    this.deps.changed();
    this.wake();
  }

  /** There is a network again, or something new to save: at once, not in 5 s. */
  wake() {
    this.woken = true;
    this.pause.cut();
    if (!this.running) void this.run();
  }

  private async run() {
    this.running = true;
    try {
      for (;;) {
        this.woken = false;
        const due = [...this.items.values()].filter((i) => i.status !== "refused");
        if (!due.length) return;
        for (const item of due) {
          this.current = item;
          await this.save(item);
          this.current = null;
        }
        if (!this.woken && [...this.items.values()].some((i) => i.status !== "refused")) await this.pause.wait(AGAIN_MS);
      }
    } finally {
      this.running = false;
    }
  }

  /** One go at one recording. What is left then waits for the next. */
  private async save(item: Item) {
    if (this.signal) this.set(item, "saving");
    let recording: Recording;
    try {
      recording = await this.deps.load(item.activityId);
    } catch {
      return this.set(item, "waiting");
    }
    if (!item.figures) {
      const { distanceMeters, movingSeconds } = recording.figures(recording.lastAt);
      item.figures = { distanceMeters, movingSeconds };
      this.deps.changed();
    }
    const { points, states, type } = recording;
    const address = `/api/athletes/${item.athleteId}/activities/${item.activityId}`;
    for (let round = 0; round <= ROUNDS; round++) {
      while (item.from < points.at.length) {
        const chunk = slice(points, item.from, item.from + CHUNK);
        const answer = await this.ask(item, `${address}/points/${item.from}`, chunk);
        if (!answer) return;
        if (thenFor(answer.status, code(answer)) !== "go-on") return this.refuse(item, answer);
        item.from += chunk.at.length;
      }
      const answer = await this.ask(item, address, { type, states, points: points.at.length }, isThisActivity(item.activityId));
      if (!answer) return;
      const then = thenFor(answer.status, code(answer));
      if (then === "go-on") return this.done(item, recording, answer.json!);
      if (then === "stop") return this.refuse(item, answer);
      const missing = answer.json?.missingFrom;
      if (typeof missing !== "number" || !Number.isInteger(missing) || missing < 0 || missing >= points.at.length) break;
      item.from = missing;
    }
    this.set(item, "waiting");
  }

  /** Up to four tries. Null: "again" every time. */
  private async ask(item: Item, path: string, body: unknown, believable: (a: Answer) => boolean = () => true): Promise<Answer | null> {
    for (let attempt = 0; ; attempt++) {
      item.requests++;
      const answer = await this.deps.send({ method: "PUT", path, as: item.athleteId, body, deadlineMs: DEADLINE_MS });
      const then = thenFor(answer.status, code(answer));
      const good = then !== "again" && (then !== "go-on" || believable(answer));
      this.set(item, good ? "saving" : "waiting", good);
      if (good) return answer;
      if (attempt === TRIES - 1) return null;
      await this.pause.wait(FIRST_PAUSE_MS * 2 ** attempt * (0.5 + (this.deps.random ?? Math.random)() / 2));
    }
  }

  private async done(item: Item, recording: Recording, activity: Record<string, unknown>) {
    const facts = Array.isArray(activity.facts) ? (activity.facts as Saved["facts"]) : [];
    try {
      await this.deps.saved({
        activityId: item.activityId, athleteId: item.athleteId, type: activity.type === "RUN" ? "RUN" : "RIDE", distanceMeters: Number(activity.distanceMeters) || 0,
        points: recording.points.at.length, requests: item.requests, deleted: activity.state === "DELETED", facts,
      }, recording);
    } catch {
      return this.set(item, "waiting"); // the copy wouldn't go: saving it again changes nothing on the server
    }
    this.items.delete(item.activityId);
    this.deps.changed();
  }

  private async refuse(item: Item, answer: Answer) {
    item.refusal = refusalOf(answer);
    this.set(item, "refused");
    await this.deps.refused(item.activityId, item.refusal).catch(() => {}); // then a reload asks once more
  }

  /** `signal` also says whether the others wait for a signal or for their turn. */
  private set(item: Item, status: Item["status"], signal = this.signal) {
    if (item.status === status && this.signal === signal) return;
    item.status = status;
    this.signal = signal;
    this.deps.changed();
  }
}

const code = (answer: Answer) => (typeof answer.json?.code === "string" ? answer.json.code : null);

/**
 * A 200 isn't enough to let go of the only copy: a hotel's or a train's network answers anything with a page of its own.
 */
const isThisActivity = (activityId: string) => ({ json }: Answer) => json?.activityId === activityId && (json.state === "COMPLETE" || json.state === "DELETED");

function refusalOf({ status, json }: Answer): Refusal {
  const text = (value: unknown) => (typeof value === "string" && value ? value.slice(0, 500) : undefined);
  const errors = Array.isArray(json?.errors) ? json.errors.slice(0, 20).map((e) => ({ field: text(e?.field) ?? "", message: text(e?.message) ?? "" })) : undefined;
  return { status, title: text(json?.title), code: text(json?.code), detail: text(json?.detail) ?? "Fellmark refused it without saying why.", ...(errors?.length ? { errors } : {}) };
}
