import { useMemo, useState } from "react";
import { cn } from "@/lib/utils";
import { AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription, AlertDialogFooter, AlertDialogHeader, AlertDialogTitle, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Failure, Figure, focusRing, Link, Mark, Name, Notice, paintOf, Quiet, textLink } from "../app/components";
import { learn, useApp, useFacts, useTitle } from "../app/context";
import { useAction, useLive } from "../app/live";
import { go } from "../app/route";
import { Sheet } from "../app/Sheet";
import type { ActivityPage, RouteAnswer } from "../app/types";
import { ApiError } from "../logic/apiError";
import { clock, kilometres, noun, speed, timeOfDay, when } from "../logic/format";
import { breaksOf } from "../logic/geometry";
import { isolated, visibleName } from "../logic/names";

const gone = (error: unknown) => error instanceof ApiError && error.status === 404;

export function ActivityScreen({ athleteId, activityId }: { athleteId: string; activityId: string }) {
  const { client, me } = useApp();
  const address = `/api/athletes/${athleteId}/activities/${activityId}`;
  const asked = useLive<ActivityPage>(address, (a, error) => (a || gone(error) ? null : 5000));
  const [changed, setChanged] = useState<ActivityPage | null>(null);
  const activity = changed ?? asked.data;
  // The route has an address of its own: this page never waits for storage.
  const route = useLive<RouteAnswer>(activity ? `${address}/route` : null, (r, error) => (r || gone(error) ? null : 5000));
  const action = useAction();
  const full = route.data?.points;
  const breaks = useMemo(() => (full && activity ? breaksOf(full.at, activity.states) : undefined), [full, activity]);
  useFacts([...(activity?.facts ?? []), ...(route.data?.facts ?? [])]);
  useTitle(activity ? `${isolated(visibleName(activity.athlete))}, ${kilometres(activity.distanceMeters)} km ${noun(activity.type)}` : "Activity");
  if (activity) learn(activity.athlete);

  if (!activity) {
    if (gone(asked.error)) return <Quiet testId="activity-not-found">There is nothing here, or it isn't yours to see. <Link to="/feed" className={textLink}>Go to the feed</Link></Quiet>;
    return asked.error ? <Failure error={asked.error} before="This activity can't be loaded right now." /> : <Quiet>Looking for it.</Quiet>;
  }
  const { type, distanceMeters, movingSeconds, elapsedSeconds, states } = activity;
  const pace = speed(type, distanceMeters, movingSeconds);
  const pauses = states.filter((s) => s.state === "PAUSED").length;
  const other = type === "RUN" ? "RIDE" : "RUN";
  return (
    <article className="grid gap-x-10 gap-y-5 md:grid-cols-[1.35fr_1fr] md:items-start">
      <div className="space-y-3">
        <Sheet line={full ?? activity.outline} version={activity.version} breaks={breaks} paint={paintOf(athleteId)} finished testId="route" kind={full ? "full" : "outline"} label={`The route, ${kilometres(distanceMeters)} km`}
          className="-mx-4 -mt-4 h-[44vh] min-h-64 border-b bg-card sm:mx-0 sm:mt-0 sm:border md:h-[min(68vh,40rem)]">
          {() => activity.points === 0 && <p className="absolute inset-0 grid place-items-center text-muted-foreground">No positions were recorded.</p>}
        </Sheet>
        {!full && route.error !== null && !gone(route.error) && <Notice tone="warn" testId="route-unavailable">The full route can't be loaded right now. This is its outline.</Notice>}
      </div>
      <div className="grid content-start gap-5">
        <header className="flex items-center gap-3">
          <Mark athleteId={athleteId} className="h-10 w-12" />
          <div className="min-w-0"><Name athlete={activity.athlete} className="block text-lg leading-tight font-semibold" /><p className="text-sm text-muted-foreground">{when(activity.startedAt)} to {timeOfDay(activity.endedAt)}</p></div>
        </header>
        <h1 data-testid="activity-distance" data-value={distanceMeters} data-type={type} className="text-[4.5rem] leading-[0.85] font-bold tracking-[-0.05em] whitespace-nowrap tabular-nums md:text-8xl">{kilometres(distanceMeters)}<span className="ml-2 text-2xl font-semibold tracking-normal text-muted-foreground">km {noun(type)}</span></h1>
        <dl className="grid grid-cols-2 gap-x-6 gap-y-4">
          <Figure testId="activity-moving" data={movingSeconds} value={clock(movingSeconds)} label="Moving" />
          <Figure testId="activity-elapsed" data={elapsedSeconds} value={clock(elapsedSeconds)} label="From start to finish" />
          {pace && <Figure value={pace.value} unit={pace.unit} label={type === "RUN" ? "Pace" : "Speed"} />}
          <Figure value={String(pauses)} label={pauses === 1 ? "Pause" : "Pauses"} />
        </dl>
        {athleteId === me && (
          <div className="space-y-3 border-t pt-4 text-sm">
            <div className="flex flex-wrap gap-x-6 gap-y-2">
              <button type="button" data-testid="change-type" disabled={action.busy} className={cn(textLink, focusRing, "cursor-pointer py-1 disabled:opacity-60")}
                onClick={() => void action.run(async () => setChanged(await client.call<ActivityPage>("PATCH", address, { type: other })))}>It was a {noun(other)}</button>
              <AlertDialog>
                <AlertDialogTrigger data-testid="delete" disabled={action.busy} className={cn(focusRing, "cursor-pointer py-1 font-medium text-error underline decoration-1 underline-offset-4 hover:decoration-2 disabled:opacity-60")}>Delete this {noun(type)}</AlertDialogTrigger>
                <AlertDialogContent>
                  <AlertDialogHeader>
                    <AlertDialogTitle>Delete this {noun(type)} for good?</AlertDialogTitle>
                    <AlertDialogDescription>Its {kilometres(distanceMeters)} km leave the feed and the boards. It can't be brought back.</AlertDialogDescription>
                  </AlertDialogHeader>
                  <AlertDialogFooter>
                    <AlertDialogCancel data-testid="keep" size="lg">Keep it</AlertDialogCancel>
                    <AlertDialogAction data-testid="confirm-delete" variant="destructive" size="lg" onClick={() => void action.run(async () => {
                      await client.call("DELETE", address);
                      go("/feed", true);
                    })}>Delete it</AlertDialogAction>
                  </AlertDialogFooter>
                </AlertDialogContent>
              </AlertDialog>
            </div>
            <Failure error={action.error} />
          </div>
        )}
        <p><Link to="/feed" className={textLink}>Back to the feed</Link></p>
      </div>
    </article>
  );
}
