import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError, del, forgetEverything, get, onSessionInDoubt, post } from "./api";
import type { Session } from "./types";

// Who is signed in. One rule keeps one user's data from the next: whenever that changes, every request under way is
// dropped, the request log is emptied, and the signed-in part of the page is built anew (its React key changes).

export type SignedIn =
  | { phase: "asking" }
  | { phase: "unreachable"; error: unknown }
  | { phase: "out"; expired: boolean }
  | { phase: "in"; session: Session; visit: number };

const OTHER_TABS = "copperbell-session-changed";

export function useSession() {
  const [state, setState] = useState<SignedIn>({ phase: "asking" });
  const now = useRef(state);
  const visit = useRef(0);
  const lastUser = useRef<string | null>(null);

  const set = useCallback((next: SignedIn) => {
    now.current = next;
    setState(next);
  }, []);

  const enter = useCallback((session: Session) => {
    const current = now.current;
    if (current.phase === "in" && current.session.username === session.username) return;
    if (current.phase !== "asking") forgetEverything();
    // Where the last user was is nobody else's business; somebody whose session ran out goes on where they were.
    if (lastUser.current !== null && lastUser.current !== session.username) window.location.hash = "";
    lastUser.current = session.username;
    set({ phase: "in", session, visit: ++visit.current });
  }, [set]);

  const leave = useCallback((expired: boolean) => {
    if (now.current.phase !== "asking") forgetEverything();
    set({ phase: "out", expired });
  }, [set]);

  const ask = useCallback(async () => {
    try {
      enter(await get<Session>("/api/session", { background: true }));
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) {
        if (now.current.phase !== "out") leave(now.current.phase === "in");
      } else if (now.current.phase !== "in" && !(e instanceof ApiError && e.code === "aborted")) {
        set({ phase: "unreachable", error: e });
      }
    }
  }, [enter, leave, set]);

  useEffect(() => {
    onSessionInDoubt((code) => {
      if (now.current.phase !== "in") return;
      if (code === "not-signed-in") leave(true);
      else ask(); // the wrong role: another tab signed in as somebody else
    });
    const otherTab = (e: StorageEvent) => {
      if (e.key === OTHER_TABS) ask();
    };
    window.addEventListener("storage", otherTab);
    ask();
    return () => window.removeEventListener("storage", otherTab);
  }, [ask, leave]);

  const signIn = useCallback(async (username: string, password: string) => {
    enter(await post<Session>("/api/session", { username, password }));
    localStorage.setItem(OTHER_TABS, String(Date.now()));
  }, [enter]);

  const signOut = useCallback(async () => {
    try {
      await del("/api/session");
    } catch (e) {
      // Already gone is as good as signed out. Anything else: the session may live on, so don't pretend it ended.
      if (!(e instanceof ApiError && e.status === 401)) throw e;
    }
    window.location.hash = "";
    leave(false);
    localStorage.setItem(OTHER_TABS, String(Date.now()));
  }, [leave]);

  return { state, ask, signIn, signOut };
}
