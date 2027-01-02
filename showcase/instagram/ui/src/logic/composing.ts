import { isDropped } from "./apiError.ts";

export interface Composed { file: File | null; caption: string; /** It is being announced. */ busy: boolean; /** Why it isn't posted. */ error: unknown }
const NOTHING: Composed = { file: null, caption: "", busy: false, error: null };

/** The post that is being made. It is kept while its owner looks at something else, and until it has been announced. */
export class Composing {
  state: Composed = NOTHING;
  private readonly start: (file: File, caption: string) => Promise<void>;
  private readonly listeners = new Set<() => void>();

  constructor(start: (file: File, caption: string) => Promise<void>) {
    this.start = start;
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  snapshot = () => this.state;

  choose = (file: File) => this.set({ file, error: null });
  write = (caption: string) => this.set({ caption });

  /** True once it is announced: its parts follow by themselves, and here is room for the next one. */
  async post(): Promise<boolean> {
    const { file, caption, busy } = this.state;
    if (busy || !file) return false;
    this.set({ busy: true, error: null });
    try {
      await this.start(file, caption);
      this.set(NOTHING);
      return true;
    } catch (error) {
      if (!isDropped(error)) this.set({ busy: false, error });
      return false;
    }
  }

  private set(change: Partial<Composed>) {
    this.state = { ...this.state, ...change };
    this.listeners.forEach((l) => l());
  }
}
