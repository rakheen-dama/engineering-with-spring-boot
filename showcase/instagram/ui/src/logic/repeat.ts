export interface Tab {
  readonly hidden: boolean;
  addEventListener(type: "visibilitychange", listener: () => void): void;
  removeEventListener(type: "visibilitychange", listener: () => void): void;
}

/**
 * Does something now, and again `every()` ms after it is done; null: not again. Once at a time. Not while the tab is hidden,
 * and at once when it is shown again.
 */
export class Repeating {
  private readonly work: (again: boolean) => Promise<void>;
  private readonly every: () => number | null;
  private readonly tab: Tab;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private running: Promise<void> | null = null;
  private planned = false;
  private ended = false;

  constructor(work: (again: boolean) => Promise<void>, every: () => number | null, tab: Tab) {
    this.work = work;
    this.every = every;
    this.tab = tab;
  }

  begin() {
    this.tab.addEventListener("visibilitychange", this.turned);
    void this.now();
  }

  now = (): Promise<void> => this.run(false);

  end() {
    this.ended = true;
    clearTimeout(this.timer);
    this.tab.removeEventListener("visibilitychange", this.turned);
  }

  private turned = () => {
    if (!this.tab.hidden && this.planned) void this.run(true);
  };

  private run(again: boolean): Promise<void> {
    if (this.ended) return Promise.resolve();
    clearTimeout(this.timer);
    this.planned = false;
    return (this.running ??= this.work(again).finally(() => {
      this.running = null;
      const ms = this.ended ? null : this.every();
      if (ms === null) return;
      this.planned = true;
      this.timer = setTimeout(() => !this.tab.hidden && void this.run(true), ms);
    }));
  }
}
