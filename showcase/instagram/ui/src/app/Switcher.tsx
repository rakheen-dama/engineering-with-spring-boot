import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import { ChevronDown } from "lucide-react";
import { cn } from "@/lib/utils";
import { Button, focusRing, Notice, Quiet } from "./components";
import { useApp } from "./context";

// Who is here: a stand-in for a sign-in.

/** Keys that change a closed select at once in some browsers: each would be another person. They open it instead. */
function openInstead(e: KeyboardEvent<HTMLSelectElement>) {
  const changes = ["ArrowDown", "ArrowUp", "ArrowLeft", "ArrowRight", "Home", "End", "PageDown", "PageUp"].includes(e.key) || (e.key.length === 1 && e.key !== " ");
  if (!changes || e.metaKey || e.ctrlKey || e.altKey || isOpen(e.currentTarget)) return;
  e.preventDefault();
  try {
    e.currentTarget.showPicker();
  } catch {
    // Then Space and Enter open it.
  }
}
const isOpen = (select: HTMLSelectElement) => {
  try {
    return select.matches(":open");
  } catch {
    return false; // a browser that doesn't know the word
  }
};

export function Switcher({ choose: become }: { choose: (person: string) => void }) {
  const { session, meta, nameOf } = useApp();
  const [asking, setAsking] = useState<string | null>(null);
  const choose = (who: string) => (session.sending ? setAsking(who) : become(who));
  const person = session.client.person;
  const people = meta?.people ?? [];
  const known = people.some((p) => p.id === person);
  return (
    <>
      {asking && <Sure who={nameOf(person!)} next={nameOf(asking)} stay={() => setAsking(null)} go={() => become(asking)} />}
      <label className="relative flex items-center">
        <span className="sr-only">You are</span>
        <select data-testid="switcher" data-person={person ?? undefined} value={known ? person! : ""} onKeyDown={openInstead} onChange={(e) => e.target.value && choose(e.target.value)}
          className={cn(focusRing, "h-10 max-w-40 cursor-pointer appearance-none truncate rounded-md border border-field bg-card pr-8 pl-3 font-medium hover:bg-muted")}>
          {!known && <option value="">Who are you?</option>}
          {people.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
        </select>
        <ChevronDown className="pointer-events-none absolute right-2.5 size-4" aria-hidden />
      </label>
    </>
  );
}

/** Their uploads end when somebody else is here. */
function Sure({ who, next, stay, go }: { who: string; next: string; stay: () => void; go: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => dialog.current!.showModal(), []);
  return (
    <dialog ref={dialog} data-testid="switch-sure" aria-labelledby="switch-sure" onClose={stay} className="m-auto w-[min(28rem,calc(100vw-2rem))] rounded-md bg-card p-6 text-foreground backdrop:bg-black/60">
      <p id="switch-sure">{who}'s upload will stop. It can go on under My drafts with the same file.</p>
      <div className="mt-6 flex flex-wrap justify-end gap-3">
        <Button data-testid="switch-stay" autoFocus onClick={stay}>Stay {who}</Button>
        <Button look="main" data-testid="switch-go" onClick={go}>Become {next}</Button>
      </div>
    </dialog>
  );
}

/** The first thing anybody sees: nothing here works for nobody. */
export function Welcome({ choose }: { choose: (person: string) => void }) {
  const { meta, metaError } = useApp();
  return (
    <section className="mx-auto max-w-[680px] px-4 py-10 min-[720px]:px-0 min-[720px]:py-20">
      <h1 className="max-w-[14ch] font-display text-5xl leading-[1.05] tracking-tight text-balance min-[720px]:text-6xl">Photos and videos from the people you follow.</h1>
      <h2 className="mt-12 font-display text-xl">Who are you?</h2>
      {meta?.people.length ? (
        <ul className="mt-3 divide-y border-y">
          {meta.people.map((p) => (
            <li key={p.id}><button type="button" data-testid={`be-${p.id}`} onClick={() => choose(p.id)} className={cn(focusRing, "w-full cursor-pointer py-3.5 text-left font-display text-2xl hover:bg-card hover:pl-3 focus-visible:-outline-offset-3")}>{p.name}</button></li>
          ))}
        </ul>
      ) : metaError ? <div className="mt-3"><Notice tone="error" testId="not-answering">Halfstop isn't answering. We keep asking.</Notice></div> : <Quiet className="late">Seeing who is here.</Quiet>}
      <p className="mt-6 max-w-[60ch] text-sm text-muted-foreground">This stands in for a sign-in: anyone who can open this page can be any of them.</p>
    </section>
  );
}
