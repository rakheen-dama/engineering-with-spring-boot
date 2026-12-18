import { useCallback, useEffect, useState } from "react";
import { actAs, onNobody } from "./api";
import { forgetUnanswered } from "./attempt";
import { keep, read } from "./keep";
import { go, currentPath } from "./route";
import type { PersonToActAs } from "./types";

// Who this tab acts as: the account switcher's choice, a stand-in for a sign-in. It is kept for the tab, so two tabs can
// be two people. One rule keeps one person's things from the next: when it changes, every request under way is dropped,
// the request log and the unanswered payments are forgotten, and the whole page below is built anew (its React key changes).

export type Acting = { role: "operator" } | ({ role: "person" } & Omit<PersonToActAs, "createdAt">);

export interface Session {
  acting: Acting | null;
  visit: number;
  /** The person this tab remembered is gone. */
  lost: boolean;
}

const KEPT = "pennywell-acting-as";

function remembered(): Acting | null {
  try {
    const kept = JSON.parse(read("sessionStorage", KEPT) ?? "null") as Acting | null;
    if (kept?.role === "operator") return kept;
    return kept?.role === "person" && /^usr_[0-9A-Za-z]{24}$/.test(kept.userId) ? kept : null;
  } catch {
    return null;
  }
}

const idOf = (acting: Acting | null) => (acting?.role === "person" ? acting.userId : (acting?.role ?? null));

function become(acting: Acting | null) {
  if (idOf(remembered()) !== idOf(acting)) forgetUnanswered();
  actAs(idOf(acting));
  // Refused, it is only this page that knows who acts: a reload asks again.
  if (!keep("sessionStorage", KEPT, acting && JSON.stringify(acting))) keep("sessionStorage", KEPT, null);
}

/** Before anything is drawn or asked. */
const first = remembered();
become(first);

export function useSession() {
  const [session, setSession] = useState<Session>({ acting: first, visit: 0, lost: false });

  const switchTo = useCallback((acting: Acting) => {
    become(acting);
    // Where the last person was is nobody else's business. The outside world is the same for everybody.
    if (currentPath() !== "/outside") go(acting.role === "operator" ? "/books" : "/", true);
    setSession((s) => ({ acting, visit: s.visit + 1, lost: false }));
  }, []);

  useEffect(() => {
    onNobody(() => {
      become(null);
      setSession((s) => ({ acting: null, visit: s.visit + 1, lost: true }));
    });
  }, []);

  return { session, switchTo };
}
