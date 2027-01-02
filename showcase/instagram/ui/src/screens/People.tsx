import { useEffect, useState, useSyncExternalStore } from "react";
import { Button, Column, Failure, Heading, Link, Notice, Quiet } from "../app/components";
import { useApp, useTitle } from "../app/context";
import { AGAIN_MS, ifAway, useAction, useAsked } from "../app/live";
import type { Person } from "../app/types";
import { isAway } from "../logic/apiError";
import { several } from "../logic/format";

export const NOT_NOW = "Not available right now";

export function People() {
  useTitle("People");
  return (
    <Column className="space-y-6">
      <Heading>People</Heading>
      <Listed />
    </Column>
  );
}

/** What the page knows of this person, whoever asked. */
export function usePerson(id: string): Person | undefined {
  const { circle } = useApp().session;
  return useSyncExternalStore(circle.subscribe, () => circle.person(id));
}

/** Everybody one can follow. */
export function Listed() {
  const { session, meta } = useApp();
  const { client, circle } = session;
  const { data, error, reload } = useAsked<{ items: Person[] }>(async (again) => {
    const ticket = circle.asking();
    const answer = await client.get<{ items: Person[] }>("/api/people", again);
    circle.heard(answer.items, ticket);
    return answer;
  }, (known, e) => (known && known.items.length < 2 ? AGAIN_MS : ifAway(e)), "people"); // they are put in one by one at the start
  // While follow-service is away: those whom one can be, whose names the gateway knows.
  const ids = (data?.items ?? (error ? (meta?.people ?? []) : [])).map((p) => p.id).filter((id) => id !== client.person);
  return (
    <div className="space-y-4">
      {isAway(error) ? <Notice tone="warn" testId="people-away" action={<Button className="min-h-10" onClick={() => void reload()}>Try again</Button>}>{NOT_NOW}: whom you follow, and how many follow them.</Notice> : <Failure error={error} />}
      {!data && !error && <Quiet className="late">Seeing who is here.</Quiet>}
      {data && ids.length === 0 && <Quiet testId="nobody-here">Nobody else is here yet.</Quiet>}
      {ids.length > 0 && <ul className="divide-y border-y">{ids.map((id) => <Row key={id} id={id} away={Boolean(error)} />)}</ul>}
    </div>
  );
}

function Row({ id, away }: { id: string; away: boolean }) {
  const { nameOf } = useApp();
  const person = usePerson(id);
  return (
    <li data-testid={`person-${id}`} className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 py-4">
      <Link to={`/people/${id}`} className="min-w-0 flex-1 basis-40 hover:underline hover:underline-offset-4">
        <span className="block truncate font-display text-xl">{nameOf(id)}</span>
        <span className="text-sm text-muted-foreground">{person && !away ? `${several(person.followers, "follower")}, follows ${person.following.toLocaleString("en-GB")}` : NOT_NOW}</span>
      </Link>
      {person && <FollowButton person={person} />}
    </li>
  );
}

/** Says what has become of it under itself. */
export function FollowButton({ person }: { person: Person }) {
  const { session } = useApp();
  const { busy, error, run, forget } = useAction();
  const follows = person.followedByMe;
  useEffect(forget, [follows, forget]);
  const press = () => run(() => session.circle.change(person.id, !follows, () => session.client.call<Person>(follows ? "DELETE" : "PUT", `/api/people/${person.id}/follow`)));
  return (
    <div className="flex flex-col items-end gap-1">
      <Button look={follows ? "plain" : "main"} busy={busy} data-testid={follows ? "unfollow" : "follow"} onClick={() => void press()} className="min-w-28" aria-label={`${follows ? "Unfollow" : "Follow"} ${person.name}`}>{follows ? "Unfollow" : "Follow"}</Button>
      {Boolean(error) && <p role="alert" data-testid="follow-failed" className="text-sm text-error">{isAway(error) ? "That isn't answering right now. Try again." : "That didn't work."}</p>}
    </div>
  );
}

/** One person, asked for on its own and again until it can be had. */
export function useAskedPerson(id: string): { person: Person | undefined; error: unknown } {
  const { client, circle } = useApp().session;
  const [heard, setHeard] = useState<string | null>(null);
  const { error } = useAsked<Person>(async (again) => {
    const ticket = circle.asking();
    const answer = await client.get<Person>(`/api/people/${id}`, again);
    circle.heard([answer], ticket);
    setHeard(id);
    return answer;
  }, (_, e) => ifAway(e), id);
  const person = usePerson(id);
  return { person: heard === id || !error ? person : undefined, error };
}
