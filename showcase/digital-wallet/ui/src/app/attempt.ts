import { useCallback, useMemo, useRef, useState } from "react";
import { ApiError, call } from "./api";
import { keep as keepInTab, read } from "./keep";

// One payment, top-up or cash-out that must not happen twice (contracts/README.md, "Idempotency keys"). Its key is made
// when the form opens. Until an answer says what happened the key stays, and so does what was asked: sending again can
// only repeat it. After such an answer the next try is another request, with a new key. It outlives its form, and while it has no answer
// the page too: neither closing the one nor reloading the other makes it answered. An answer stays until it was seen.

export type Phase = "filling" | "sending" | "unanswered" | "answered";

interface State<B, A> {
  phase: Phase;
  key: string;
  /** What was asked last. */
  asked: B | null;
  answer: A | null;
  /** The answer was the first one's, repeated: this key had been used. */
  repeated: boolean;
  error: ApiError | null;
  /** The person has seen the answer or the refusal. */
  seen: boolean;
  /** Whether the key would survive a reload. It is in memory in any case, and that is what Send again uses. */
  kept: boolean;
}

export interface Attempt<B, A> extends State<B, A> {
  /** The form opens: something new, unless the last one has no answer yet, or one nobody has seen. */
  open: () => void;
  send: (body: B) => Promise<void>;
  see: () => void;
  /** The person has looked and doesn't want to send it again. */
  forget: () => void;
}

// ── what survives a reload: only requests without an answer, only of whoever acts in this tab ──

const KEPT = "pennywell-unanswered";
type Kept = Record<string, { key: string; asked: unknown }>;

function kept(): Kept {
  try {
    return (JSON.parse(read("sessionStorage", KEPT) ?? "{}") as Kept | null) ?? {};
  } catch {
    return {};
  }
}

/** False: the browser doesn't let us. */
function keep(path: string, request: Kept[string] | null): boolean {
  const { [path]: _, ...others } = kept();
  const left = request ? { ...others, [path]: request } : others;
  return keepInTab("sessionStorage", KEPT, Object.keys(left).length ? JSON.stringify(left) : null);
}

/** Somebody else acts in this tab from now on. */
export const forgetUnanswered = () => void keepInTab("sessionStorage", KEPT, null);

/** getRandomValues, unlike randomUUID, also works on a page served over plain http from another host. */
const newKey = () => Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, "0")).join("");

const fresh = <B, A>(): State<B, A> => ({ phase: "filling", key: newKey(), asked: null, answer: null, repeated: false, error: null, seen: false, kept: true });

function before<B, A>(path: string): State<B, A> {
  const request = kept()[path];
  if (!request?.key || !request.asked) return fresh();
  return { ...fresh<B, A>(), phase: "unanswered", key: request.key, asked: request.asked as B, error: new ApiError(0, "No answer", "The page was loaded again before one came", null) };
}

export function useAttempt<B, A>(path: string, changed: () => void): Attempt<B, A> {
  const [state, setState] = useState<State<B, A>>(() => before(path));
  const now = useRef(state); // what the second click of a double click sees, before anything is drawn

  const set = useCallback((next: State<B, A>) => {
    now.current = next;
    setState(next);
  }, []);

  const open = useCallback(() => {
    const { phase, error, seen } = now.current;
    if ((phase === "filling" && (seen || !error)) || (phase === "answered" && seen)) set(fresh());
  }, [set]);

  const see = useCallback(() => {
    if (!now.current.seen) set({ ...now.current, seen: true });
  }, [set]);

  const forget = useCallback(() => {
    keep(path, null);
    set(fresh());
  }, [path, set]);

  const send = useCallback(
    async (body: B) => {
      const last = now.current;
      if (last.phase === "sending" || last.phase === "answered") return;
      const asked = last.phase === "unanswered" && last.asked ? last.asked : body;
      const asking: State<B, A> = { ...last, asked, seen: false };
      // First into memory, where the second click and Send again find it; then, if the browser lets us, for a reload.
      set({ ...asking, phase: "sending" });
      const saved = keep(path, { key: last.key, asked });
      if (saved !== asking.kept) {
        asking.kept = saved;
        set({ ...asking, phase: "sending" });
      }
      try {
        const { status, body: answer } = await call<A>("POST", path, asked, { key: last.key });
        keep(path, null);
        set({ ...asking, phase: "answered", answer, repeated: status === 200, error: null });
      } catch (e) {
        const error = e instanceof ApiError ? e : new ApiError(0, "No answer", String(e), null);
        if (error.aborted) return;
        if (!error.noAnswer) keep(path, null);
        set(error.noAnswer ? { ...asking, phase: "unanswered", error } : { ...fresh<B, A>(), asked, error });
      }
      changed();
    },
    [path, changed, set],
  );

  return useMemo(() => ({ ...state, open, send, see, forget }), [state, open, send, see, forget]);
}
