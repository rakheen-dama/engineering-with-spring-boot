import { Copy } from "./copy.ts";
import type { Journal } from "./journal.ts";
import { LiveSender } from "./liveSender.ts";
import type { NoPosition, Source, Watch } from "./positions.ts";
import { Recording, Unreadable } from "./recording.ts";
import { Saver, type OnPhone, type Saved } from "./saver.ts";
import { Pause, type Send } from "./send.ts";
import { noPoints, type ActivityType, type Refusal, type Stored } from "./types.ts";

const WRITE_EVERY_MS = 8_000;
const AGAIN_MS = 5_000;
/** So long without a point taken while recording, and the athlete is told. */
const QUIET_MS = 15_000;

/**
 * `starting`: finding out. `elsewhere`: another tab of this browser records and saves. `broken`: the journal can't be read, so
 * nothing is recorded; it is tried again.
 */
export type Phase = "starting" | "elsewhere" | "broken" | "ready";

export interface Kept extends OnPhone {
  /** The journal hasn't all of it: it goes with this page. */
  onlyHere: boolean;
}

export interface View {
  phase: Phase;
  /** The name of what went wrong, while `broken`. */
  broken: string | null;
  /** The activity under way; the same object all along, so look at `version`. */
  recording: Recording | null;
  version: number;
  /** A button was pressed whose write isn't done: start, or finish. */
  busy: boolean;
  /** No point was taken lately, and why. Until one is. */
  noPosition: NoPosition | null;
  /** The last write failed: what is recorded is in this page's memory only. */
  notWritten: boolean;
  /** Null: not asked for, or not known. */
  friendsSee: boolean | null;
  liveCarried: number | null;
  /** By `ticks()`. */
  writtenAt: number | null;
  onPhone: Kept[];
  saved: Saved | null;
  /** The recorder finished the last activity by itself. */
  wasFull: boolean;
}

export interface RecorderDeps {
  journal: Journal;
  send: Send;
  /** Calls back when this tab has the recorder to itself, and before that, at most once, if another tab has it now. */
  lock: (mine: () => void, elsewhere: () => void) => void;
  watch: (recording: Recording) => Watch;
  now: () => number;
  /** Milliseconds that no clock setting changes. */
  ticks: () => number;
  random?: () => number;
}

/**
 * The phone's recorder (contracts/recording.md). One tab has it. Button presses are written at once, points with the first one
 * that comes 8 s after the last write; whatever happens to the page, the journal says how to go on.
 */
export class Recorder {
  private readonly deps: RecorderDeps;
  private readonly saver: Saver;
  private readonly listeners = new Set<() => void>();
  private view: View = {
    phase: "starting", broken: null, recording: null, version: 0, busy: false, noPosition: null, notWritten: false, friendsSee: null, liveCarried: null, writtenAt: null, onPhone: [], saved: null, wasFull: false,
  };
  private source: Source | null = null;
  private live: LiveSender | null = null;
  /** Of the activity under way. */
  private copy: Copy | null = null;
  /** Everything recorded or gone on with in this page, until the server has it. */
  private readonly copies = new Map<string, Copy>();
  /** Of the shared ones among them: each knows whether friends have heard of the end. */
  private readonly senders = new Map<string, LiveSender>();
  private readonly reading = new Pause();
  private quiet: ReturnType<typeof setTimeout> | undefined;
  /** The time of the last position that came too early to count, and whether such times go up: then it is the clocks, not an echo. */
  private early = { at: Infinity, again: false };

  constructor(deps: RecorderDeps) {
    this.deps = deps;
    this.saver = new Saver({
      send: deps.send, random: deps.random,
      load: async (id) => this.load(id),
      refused: async (id, refusal) => {
        const copy = this.copies.get(id);
        if (!copy) return deps.journal.refuse(id, refusal);
        copy.refusal = refusal;
        await copy.write();
      },
      saved: async (saved, recording) => {
        await this.copies.get(saved.activityId)?.close();
        this.copies.delete(saved.activityId);
        this.show({ saved });
        const forgotten = this.forget(saved.activityId);
        const sender = this.senders.get(saved.activityId) ?? this.senderOf(recording);
        this.senders.delete(saved.activityId);
        if (recording.share) void sender.tellEndAgain(); // nothing waits for it
        await forgotten;
      },
      changed: () => this.showCopies(),
    });
  }

  // ── For the page ──

  get snapshot(): View {
    return this.view;
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };

  open() {
    this.deps.lock(() => void this.take(), () => this.show({ phase: "elsewhere" }));
  }

  /** False: the phone couldn't write it down, and nothing has started. */
  async start(athleteId: string, type: ActivityType, share: boolean): Promise<boolean> {
    if (this.view.phase !== "ready" || this.view.recording || this.view.busy) return true;
    this.show({ busy: true, wasFull: false, saved: null });
    const recording = Recording.start(athleteId, type, share, this.deps.now());
    const copy = this.copyOf(recording, false);
    if (!(await copy.write())) {
      await copy.close();
      this.show({ busy: false });
      return false;
    }
    this.goOn(copy);
    this.show({ busy: false });
    return true;
  }

  pause() {
    this.source?.moving(false);
    if (!this.view.recording?.press("PAUSED", this.deps.now())) return;
    clearTimeout(this.quiet);
    this.pressed();
  }

  resume() {
    if (!this.view.recording?.press("STARTED", this.deps.now())) return;
    this.listen();
    this.pressed();
    this.source?.moving(true);
  }

  finish(wasFull = false) {
    const { copy } = this;
    this.source?.moving(false);
    if (!copy?.recording.press("COMPLETE", this.deps.now())) return;
    this.source?.stop();
    this.source = null;
    clearTimeout(this.quiet);
    this.show({ busy: true, wasFull, noPosition: null, version: this.view.version + 1 });
    this.live?.changed();
    // Written down or not: it can be sent, and the next one can start. The copy goes on trying.
    void copy.write().then(() => {
      this.copy = this.live = null;
      this.show({ recording: null, busy: false, friendsSee: null, notWritten: false });
      const { activityId, athleteId, type } = copy.recording;
      this.saver.add({ activityId, athleteId, type, measured: copy.recording.figures(this.deps.now()) });
    });
  }

  /** There may be a network again, or the page is looked at again: try now. */
  wake() {
    this.saver.wake();
    this.reading.cut();
    for (const copy of this.copies.values()) if (copy.failing) void copy.write();
  }

  /** As contracts/examples/recording-file.json. */
  async file(activityId: string): Promise<object> {
    const here = this.copies.get(activityId)?.recording;
    if (here) return { activityId, athleteId: here.athleteId, type: here.type, states: here.states, points: here.points };
    const { journal } = this.deps;
    const [stored, entries] = [(await journal.recordings()).find((r) => r.activityId === activityId), await journal.entries(activityId)];
    if (!stored) throw new Error("not on this phone");
    const points = noPoints();
    for (const column of ["lat", "lon", "at"] as const) points[column] = entries.flatMap((e) => e.points?.[column] ?? []);
    return { activityId, athleteId: stored.athleteId, type: stored.type, states: entries.flatMap((e) => e.states ?? []), points };
  }

  // ── Inside ──

  /** This tab has the recorder: what did the one before it leave? */
  private async take() {
    let left: Awaited<ReturnType<Recorder["leftBehind"]>> | null = null;
    while (!left) {
      try {
        left = await this.leftBehind();
      } catch (e) {
        this.show({ phase: "broken", broken: e instanceof Error ? e.name : "Error" });
        await this.reading.wait(AGAIN_MS);
      }
    }
    if (left.open) this.goOn(this.copyOf(left.open, true));
    this.show({ phase: "ready", broken: null });
    left.waiting.forEach((stored) => this.saver.add(stored));
  }

  private async leftBehind(): Promise<{ open: Recording | null; waiting: Pick<Stored, "activityId" | "athleteId" | "type" | "refusal">[] }> {
    const all = await this.deps.journal.recordings();
    const waiting = [];
    let open: Recording | null = null;
    for (const stored of all.sort((a, b) => (a.activityId < b.activityId ? -1 : 1))) {
      const found = stored.status === "recording" ? await this.read(stored) : stored;
      if (!(found instanceof Recording)) {
        waiting.push(found);
        continue;
      }
      if (open) waiting.push(await this.close(open)); // there is never more than one; but if there were, none would be lost
      open = found;
    }
    return { open, waiting };
  }

  private async load(activityId: string): Promise<Recording> {
    const here = this.copies.get(activityId)?.recording;
    if (here) return here;
    const stored = (await this.deps.journal.recordings()).find((r) => r.activityId === activityId);
    if (!stored) throw new Error("not on this phone");
    const found = await this.read(stored);
    if (found instanceof Recording) return found;
    this.saver.add(found);
    throw new Unreadable();
  }

  /** If it can't be understood it is put aside, not deleted: it can still be saved as a file. */
  private async read(stored: Stored): Promise<Recording | Stored> {
    const entries = await this.deps.journal.entries(stored.activityId);
    try {
      return Recording.from(stored, entries);
    } catch (e) {
      if (!(e instanceof Unreadable || e instanceof TypeError)) throw e;
      const refusal: Refusal = { status: 0, code: "unreadable", detail: "This phone can't read its own copy any more, so it wasn't sent." };
      await this.deps.journal.refuse(stored.activityId, refusal);
      return { ...stored, refusal };
    }
  }

  private async close(recording: Recording) {
    const { states, points, activityId, athleteId, type } = recording;
    const written = [states.length, points.at.length] as const;
    recording.press("COMPLETE", recording.lastAt);
    await this.deps.journal.finish(recording.since(...written));
    return { activityId, athleteId, type, refusal: null };
  }

  /** The server has it. Should the journal not let go of it now, it is asked again: saving it once more would change nothing. */
  private async forget(activityId: string) {
    try {
      await this.deps.journal.forget(activityId);
    } catch {
      setTimeout(() => void this.forget(activityId), AGAIN_MS);
    }
  }

  private copyOf(recording: Recording, fromJournal: boolean): Copy {
    return new Copy(recording, fromJournal, this.deps.journal, this.deps.ticks, () => this.showCopies());
  }

  private senderOf(recording: Recording): LiveSender {
    return new LiveSender(recording, this.deps.send, this.deps.now, (ok) => {
      if (this.view.recording === recording) this.show({ friendsSee: ok, liveCarried: this.live?.carried ?? null });
    });
  }

  /** From the start, or from where a page that died left it. */
  private goOn(copy: Copy) {
    const { recording } = copy;
    this.copy = copy;
    this.copies.set(recording.activityId, copy);
    this.live = recording.share ? this.senderOf(recording) : null;
    if (this.live) this.senders.set(recording.activityId, this.live);
    this.show({ recording, version: 0, noPosition: null, friendsSee: null, liveCarried: null });
    this.showCopies();
    if (recording.state === "RECORDING") this.listen();
    this.source = this.deps.watch(recording)((position) => {
      if (!recording.take(position)) return this.dropped(position.at);
      this.listen();
      this.show({ noPosition: null, version: this.view.version + 1 });
      this.live?.changed();
      if (recording.full) this.finish(true);
      else if (this.deps.ticks() - copy.lastWrite >= WRITE_EVERY_MS) void copy.write();
    }, (why) => why === "not-allowed" && this.show({ noPosition: why })); // any other error is passing: what counts is whether points are taken
    this.live?.changed();
    if (recording.full) this.finish(true);
  }

  /** From now on a point is expected. */
  private listen() {
    clearTimeout(this.quiet);
    this.early = { at: Infinity, again: false };
    this.quiet = setTimeout(() => this.view.noPosition === null && this.show({ noPosition: this.early.again ? "behind" : "none" }), QUIET_MS);
  }

  private dropped(at: number) {
    const { recording, noPosition } = this.view;
    if (recording?.state !== "RECORDING" || at >= recording.lastAt) return;
    this.early = { at, again: this.early.again || at > this.early.at };
    if (noPosition === "none" && this.early.again) this.show({ noPosition: "behind" });
  }

  private pressed() {
    this.show({ version: this.view.version + 1 });
    if (this.view.recording?.full) return this.finish(true);
    this.live?.changed();
    void this.copy?.write();
  }

  private showCopies() {
    const { copy } = this;
    this.show({
      ...(copy ? { notWritten: copy.failing, writtenAt: copy.writtenAt } : {}),
      onPhone: this.saver.list.map((item) => ({ ...item, onlyHere: this.copies.get(item.activityId)?.failing ?? false })),
    });
  }

  private show(change: Partial<View>) {
    this.view = { ...this.view, ...change };
    this.listeners.forEach((l) => l());
  }
}
