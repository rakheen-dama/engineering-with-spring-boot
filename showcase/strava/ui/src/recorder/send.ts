/** An answer, or that there was none: status 0. Never throws. */
export interface Answer {
  status: number;
  /** null: no body, or none that is JSON. */
  json: Record<string, unknown> | null;
}

/** Asks the gateway as this athlete, who needn't be the one chosen in the switcher. */
export type Send = (request: { method: "PUT" | "POST"; path: string; as: string; body: unknown; deadlineMs: number }) => Promise<Answer>;

/** A wait that can be cut short. */
export class Pause {
  private end: (() => void) | null = null;

  wait(ms: number): Promise<void> {
    return new Promise((resolve) => {
      const timer = setTimeout(() => this.cut(), ms);
      this.end = () => {
        clearTimeout(timer);
        resolve();
      };
    });
  }

  cut() {
    this.end?.();
    this.end = null;
  }
}
