import { useState, type FormEvent } from "react";
import { cn } from "@/lib/utils";
import { Failure, focusRing, Link, Mark, Name, Notice, Quiet, textLink } from "../app/components";
import { learn, useApp, useTitle } from "../app/context";
import { useAction, useLive } from "../app/live";
import type { Companion, Companions, Friend, Items } from "../app/types";
import { followPath } from "../logic/address";
import { ApiError } from "../logic/apiError";
import { country, kilometres, noun, timeOfDay } from "../logic/format";
import { ATHLETE_ID, isolated, visibleName } from "../logic/names";

const small = cn(focusRing, "min-h-10 cursor-pointer rounded-xl px-4 text-sm font-semibold disabled:cursor-default disabled:opacity-50");
const primary = cn(small, "bg-primary text-primary-foreground hover:bg-primary/90");
const plain = cn(small, "border-2 border-border bg-card hover:border-foreground");

export function Friends() {
  const { client, me, meta, people } = useApp();
  useTitle("Friends");
  const friends = useLive<Items<Friend>>("/api/friends", () => 10_000);
  const action = useAction();
  const [withdrawn, setWithdrawn] = useState<Friend | null>(null);
  const items = friends.data?.items ?? [];
  learn(...items.map((f) => f.athlete));
  const say = (yes: boolean, friendId: string) => client.call<Friend>(yes ? "PUT" : "DELETE", `/api/friends/${friendId}`);
  const answer = (yes: boolean, friend: Friend) => action.run(async () => {
    await say(yes, friend.athlete.athleteId);
    setWithdrawn(yes ? null : friend);
    await friends.reload();
  });
  return (
    <div className="max-w-2xl space-y-10">
      <section className="space-y-4">
        <h1 className="text-3xl font-bold tracking-tight sm:text-4xl">Friends</h1>
        <p className="max-w-prose text-muted-foreground">Friends see each other's activities and can follow each other live. It takes a yes from both, and either can take it back.</p>
        {withdrawn && <Notice testId="withdrawn" action={<button type="button" data-testid="undo-withdraw" disabled={action.busy} onClick={() => void answer(true, withdrawn)} className={cn(textLink, focusRing, "cursor-pointer")}>Undo</button>}><Name athlete={withdrawn.athlete} /> can't see you any more.</Notice>}
        <Failure error={action.error} />
        {!friends.data ? friends.error ? <Failure error={friends.error} before="Your friends can't be loaded right now." /> : <Quiet>Looking for your friends.</Quiet>
          : items.length === 0 ? <Quiet testId="no-friends">Nobody yet. Ask somebody below.</Quiet> : (
          <ul className="divide-y border-y">
            {items.map((f) => {
              const { athlete, status } = f;
              const to = isolated(visibleName(athlete));
              return (
                <li key={athlete.athleteId} data-testid={`friend-${athlete.athleteId}`} data-status={status} className="flex flex-wrap items-center gap-x-3 gap-y-2 py-3">
                  <Mark athleteId={athlete.athleteId} className="h-10 w-12" />
                  <span className="min-w-32 flex-1"><Name athlete={athlete} className="block text-lg leading-tight font-semibold" /><span className="text-sm text-muted-foreground">{status === "friends" ? country(athlete.country) : status === "asked" ? "Asked, no answer yet" : "Asks to be your friend"}</span></span>
                  <span className="flex gap-2">
                    {status === "asks-you" && <button type="button" data-testid={`accept-${athlete.athleteId}`} disabled={action.busy} onClick={() => void answer(true, f)} aria-label={`Accept ${to}`} className={primary}>Accept</button>}
                    <button type="button" data-testid={`withdraw-${athlete.athleteId}`} disabled={action.busy} onClick={() => void answer(false, f)} aria-label={`${NO[status]}: ${to}`} className={plain}>{NO[status]}</button>
                  </span>
                </li>
              );
            })}
          </ul>
        )}
        <Ask ask={(id) => action.run(async () => {
          await say(true, id);
          setWithdrawn(null);
          await friends.reload();
        })} busy={action.busy} known={(people.data?.items ?? []).filter((p) => p.athleteId !== me && !items.some((f) => f.athlete.athleteId === p.athleteId))} />
      </section>
      {meta?.demo && <CompanionsList friends={items} />}
    </div>
  );
}
const NO: Record<Friend["status"], string> = { friends: "Withdraw", asked: "Take back", "asks-you": "Decline" };

function Ask({ ask, busy, known }: { ask: (id: string) => Promise<void>; busy: boolean; known: { athleteId: string; name: string }[] }) {
  const [id, setId] = useState("");
  const [wrong, setWrong] = useState(false);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const asked = id.trim().toLowerCase();
    const fits = ATHLETE_ID.test(asked);
    setWrong(!fits);
    if (!fits) return;
    await ask(asked);
    setId("");
  };
  return (
    <form onSubmit={(e) => void submit(e)} className="space-y-1.5" noValidate>
      <label htmlFor="ask-id" className="block font-semibold">Ask somebody</label>
      <div className="flex max-w-md gap-2">
        <input id="ask-id" data-testid="ask-id" list="known" value={id} onChange={(e) => setId(e.target.value)} autoComplete="off" autoCapitalize="none" spellCheck={false} maxLength={32} placeholder="Their Fellmark id, like cleo" aria-invalid={wrong} aria-describedby={wrong ? "ask-wrong" : undefined}
          className={cn(focusRing, "min-h-10 min-w-0 flex-1 rounded-xl border-2 border-input bg-card px-3 placeholder:text-muted-foreground")} />
        <datalist id="known">{known.map((p) => <option key={p.athleteId} value={p.athleteId}>{p.name}</option>)}</datalist>
        <button type="submit" data-testid="ask" disabled={busy} className={primary}>Ask</button>
      </div>
      {wrong && <p id="ask-wrong" role="alert" className="text-sm text-error">An id has 2 to 32 small letters, digits or dashes, and begins with a letter.</p>}
    </form>
  );
}

/** The demo's other athletes. Not part of Fellmark: they have phones of their own. */
function CompanionsList({ friends }: { friends: Friend[] }) {
  const { client, me } = useApp();
  const companions = useLive<Companions>("/api/companions", () => 5000, true);
  const action = useAction();
  const [minutes, setMinutes] = useState(10);
  const change = (method: "POST" | "DELETE", id: string) => action.run(async () => {
    await client.call(method, `/api/companions/${id}/outing`, method === "POST" ? { minutes } : undefined);
    await companions.reload();
  });
  return (
    <section className="space-y-4">
      <h2 className="text-2xl font-bold tracking-tight">Send a companion out</h2>
      <p className="max-w-prose text-muted-foreground">For trying it out: these athletes have simulated phones that share live and save like yours. You can follow those who are your friends.</p>
      <label className="flex items-center gap-2 text-sm"><span>For</span>
        <select data-testid="minutes" value={minutes} onChange={(e) => setMinutes(Number(e.target.value))} className={cn(focusRing, "h-10 rounded-xl border-2 border-border bg-card px-2 font-medium")}>{[2, 5, 10, 30, 60].map((m) => <option key={m} value={m}>{m} minutes</option>)}</select>
      </label>
      <Failure error={action.error} />
      {companions.error !== null ? <Notice tone="warn" testId="companions-unavailable">{companions.error instanceof ApiError && companions.error.status === 404 ? "There are no companions here." : "The companions aren't answering"}</Notice> : !companions.data ? <Quiet>Looking for the companions.</Quiet> : (
        <ul className="divide-y border-y">
          {companions.data.items.map((c) => <CompanionRow key={c.athlete.athleteId} companion={c} busy={action.busy} change={change} followable={c.athlete.athleteId !== me && friends.some((f) => f.status === "friends" && f.athlete.athleteId === c.athlete.athleteId)} />)}
        </ul>
      )}
    </section>
  );
}

function CompanionRow({ companion: c, busy, change, followable }: { companion: Companion; busy: boolean; change: (method: "POST" | "DELETE", id: string) => Promise<void>; followable: boolean }) {
  const { athleteId } = c.athlete;
  const name = isolated(visibleName(c.athlete));
  return (
    <li data-testid={`companion-${athleteId}`} data-out={c.outing !== null} className="flex flex-wrap items-center gap-x-3 gap-y-2 py-3">
      <Mark athleteId={athleteId} className="h-10 w-12" />
      <span className="min-w-32 flex-1">
        <Name athlete={c.athlete} className="block text-lg leading-tight font-semibold" />
        <span className="text-sm text-muted-foreground">{c.outing ? `On a ${noun(c.type)} until ${timeOfDay(c.outing.endsAt)}, ${kilometres(c.outing.distanceMeters)} km so far` : c.type === "RUN" ? "Runs" : "Rides"}{c.unsaved > 0 && `, ${c.unsaved} not saved yet`}</span>
      </span>
      <span className="flex items-center gap-3">
        {c.outing && followable && <Link to={followPath(athleteId)} className={cn(textLink, "text-sm")}>Follow</Link>}
        {c.outing ? <button type="button" data-testid={`call-back-${athleteId}`} disabled={busy} onClick={() => void change("DELETE", athleteId)} aria-label={`Call ${name} back`} className={plain}>Call back</button>
          : <button type="button" data-testid={`send-out-${athleteId}`} disabled={busy} onClick={() => void change("POST", athleteId)} aria-label={`Send ${name} out`} className={plain}>Send out</button>}
      </span>
    </li>
  );
}
