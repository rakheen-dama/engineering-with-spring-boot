import { useState } from "react";
import { cn } from "@/lib/utils";
import { clock, day, minutes, money } from "../logic/format";
import { distance, whereabouts } from "../logic/names";
import { Failure, Notice, Quiet, Stone } from "../app/components";
import { useApp, useTitle } from "../app/context";
import { useAction, useLive } from "../app/live";
import type { Ride, Trips as Page } from "../app/types";

const LIMIT = 20;

/** The rides that are over, the latest first. */
export function Trips() {
  useTitle("Trips");
  const { client, me } = useApp();
  const first = useLive<Page>(`/api/rides?limit=${LIMIT}`, (_, error) => (error ? 3000 : null));
  const [more, setMore] = useState<Page[]>([]);
  const loading = useAction();
  const pages = first.data ? [first.data, ...more] : [];
  const trips = pages.flatMap((p) => p.items);
  const cursor = pages.at(-1)?.nextCursor;
  const driving = me?.role === "DRIVER";
  return (
    <section className="mx-auto max-w-3xl px-4 py-6 sm:px-6 sm:py-10">
      <h1 className="font-sign text-4xl leading-none">Trips</h1>
      {first.error ? <div className="mt-4"><Notice tone="error" testId="not-answering">Kerbline isn't answering. Your trips aren't lost. Asking again.</Notice></div> : !first.data && <Quiet className="late">Getting your trips.</Quiet>}
      {first.data && trips.length === 0 && <Quiet testId="no-trips">{driving ? "You haven't driven anybody yet. Go on duty under Drive." : "No trips yet. Your first one appears here when it is over."}</Quiet>}
      <ul className="mt-6 space-y-6">
        {trips.map((ride) => <Trip key={ride.rideId} ride={ride} driving={driving} />)}
      </ul>
      <div className="mt-6 space-y-3">
        <Failure error={loading.error} />
        {cursor && <Stone data-testid="more-trips" busy={loading.busy} onClick={() => loading.run(async () => {
          const next = await client.get<Page>(`/api/rides?limit=${LIMIT}&cursor=${encodeURIComponent(cursor)}`);
          setMore((m) => [...m, next]);
        })}>Show older trips</Stone>}
      </div>
    </section>
  );
}

function outcome(ride: Ride, driving: boolean): { word: string; tone: string } {
  if (ride.status === "COMPLETED") return { word: "Arrived", tone: "text-ok" };
  if (ride.status === "NO_DRIVERS") return { word: "Nobody was found", tone: "text-warn" };
  const mine = (ride.cancelledBy === "DRIVER") === driving;
  return { word: mine ? "You cancelled" : driving ? "The rider cancelled" : "The driver cancelled", tone: "text-error" };
}

function Trip({ ride, driving }: { ride: Ride; driving: boolean }) {
  const { word, tone } = outcome(ride, driving);
  const done = ride.status === "COMPLETED";
  const other = driving ? ride.riderName : ride.driver?.name;
  return (
    <li data-testid={`trip-${ride.rideId}`} data-status={ride.status} data-cents={ride.cents} className="grid grid-cols-[1rem_1fr_auto] gap-x-4">
      {/* The way: a ring, a lane, a square, as on the map. */}
      <svg aria-hidden viewBox="0 0 16 64" className="h-16 w-4 text-foreground"><path d="M8 14v34" stroke="currentColor" strokeWidth="2.5" strokeDasharray="7 5" /><circle cx="8" cy="8" r="5" fill="none" stroke="currentColor" strokeWidth="3" /><rect x="2" y="50" width="12" height="12" fill="currentColor" /></svg>
      <div className="flex min-w-0 flex-col justify-between">
        <p><span className="sr-only">From </span>{whereabouts(ride.pickup)}</p>
        <p><span className="sr-only">To </span>{whereabouts(ride.destination)}</p>
      </div>
      <div className="text-right">
        <p className={cn("font-sign text-2xl leading-none tabular-nums", !done && "text-muted-foreground line-through")}>{money(ride.cents)}</p>
      </div>
      <p className="col-start-2 col-end-4 mt-1.5 text-sm text-muted-foreground"><span className={cn("font-semibold", tone)}>{word}.</span> {day(ride.requestedAt)}, {clock(ride.requestedAt)}{other && ` with ${other}`}{done && `, ${distance(ride.metres)}, about ${minutes(ride.seconds)}`}</p>
    </li>
  );
}
