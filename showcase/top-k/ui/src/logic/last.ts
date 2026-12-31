import { insist } from "./insist.ts";

type Pause = (ms: number) => Promise<void>;

/**
 * Buttons that change the same thing (start and stop): the last press wins. It is sent at once; and once more when those
 * before it have been answered or given up, since they may have been carried out after it. Only for what may be repeated.
 */
export class LastWins {
  private turn = 0;
  private readonly open = new Set<Promise<unknown>>();
  private readonly pause: Pause | undefined;

  constructor(pause?: Pause) {
    this.pause = pause;
  }

  /** False: another press came after this one, so nobody waits for its answer. */
  async press<T>(send: () => Promise<T>, got: (answer: T) => void): Promise<boolean> {
    const mine = ++this.turn;
    const last = () => mine === this.turn;
    const before = [...this.open];
    const attempt = () => {
      const asked = send();
      this.open.add(asked);
      const over = () => void this.open.delete(asked);
      asked.then(over, over);
      return asked;
    };
    const through = async () => {
      try {
        const answer = await insist(attempt, this.pause, last);
        if (last()) got(answer);
        return null;
      } catch (error) {
        return { error };
      }
    };
    let failed = await through();
    if (before.length > 0 && last()) {
      await Promise.allSettled(before);
      if (last()) failed = await through();
    }
    if (!last()) return false;
    if (failed) throw failed.error;
    return true;
  }
}
