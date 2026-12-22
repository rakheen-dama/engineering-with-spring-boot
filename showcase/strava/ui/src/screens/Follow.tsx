import { useEffect, useRef, useState } from "react";
import { Figure, Link, Mark, Name, Notice, paintOf, textLink } from "../app/components";
import { POLL_DEADLINE_MS } from "../app/api";
import { useApp, useFacts, useNames, useTitle } from "../app/context";
import { useRepeat } from "../app/live";
import { Sheet } from "../app/Sheet";
import { Follower, type FollowState, type LiveView } from "../follow/follower";
import { ApiError } from "../logic/apiError";
import { clock, kilometres, noun, timeOfDay } from "../logic/format";
import { isolated } from "../logic/names";
import type { Line, Sheet as Scale } from "../logic/geometry";

/** Where a friend was ten seconds ago (contracts/live.md). */
export function Follow({ athleteId }: { athleteId: string }) {
  const { client } = useApp();
  const name = useNames([athleteId])(athleteId);
  useTitle(`Follow ${isolated(name)}`);
  const [follower] = useState(() => new Follower(() => performance.now()));
  const [, redraw] = useState(0);
  useRepeat(async (again) => {
    try {
      follower.answered(await client.get<LiveView>(follower.path(athleteId), { background: again, deadlineMs: POLL_DEADLINE_MS }));
    } catch (e) {
      if (e instanceof ApiError && e.dropped) return;
      follower.failed(e);
    }
    redraw((n) => n + 1);
  }, () => 2000, athleteId);
  const { state, view, brought } = follower;
  useFacts(brought === null ? [] : [{ key: "poll", text: `this poll brought ${brought} new point${brought === 1 ? "" : "s"}` }]);
  return (
    <section className="grid gap-x-10 gap-y-4 md:grid-cols-[1.35fr_1fr] md:items-start">
      {view ? <Way follower={follower} athleteId={athleteId} name={name} /> : null}
      <div className="grid content-start gap-4 md:col-start-2">
        <h1 className="flex items-center gap-3 text-3xl font-bold tracking-tight"><Mark athleteId={athleteId} className="h-10 w-12" /><Name athlete={{ athleteId, name }} /></h1>
        <State state={state} view={view} name={name} />
        {view && (
          <dl className="flex flex-wrap gap-x-10 gap-y-3">
            <Figure value={kilometres(view.distanceMeters)} unit="km" label={view.type === "RUN" ? "Run so far" : "Ridden so far"} />
            <Figure value={clock(view.movingSeconds)} label="Moving" />
          </dl>
        )}
        {view && <p className="text-sm text-muted-foreground">The marker is 10 s behind, so that it can move steadily. Squares, not a map: north is up.</p>}
        <p><Link to="/feed" className={textLink}>Back to the feed</Link></p>
      </div>
    </section>
  );
}

function State({ state, view, name }: { state: FollowState; view: LiveView | null; name: string }) {
  const who = <bdi>{name}</bdi>;
  const type = view ? noun(view.type) : "";
  const says: Record<FollowState, React.ReactNode> = {
    asking: "Looking for the signal.",
    RECORDING: <>Out on a {type}, 10 s behind</>, PAUSED: <>Paused. {who} is taking a break.</>, FINISHED: <>Finished. The {type} is in the feed once the phone has saved it.</>,
    "no-signal": <>No signal since {view && timeOfDay(view.heardAt)}. The phone still records, and the way will be filled in.</>,
    "not-out": <>{who} isn't out right now, or doesn't share it with you. This page looks again every two seconds.</>,
    unavailable: "Following isn't available right now. This page keeps trying.",
  };
  const tone = state === "RECORDING" || state === "FINISHED" ? "ok" : state === "no-signal" || state === "unavailable" ? "warn" : "info";
  return <div data-testid="follow-state" data-state={state}><Notice tone={tone}>{says[state]}</Notice></div>;
}

/** The line behind the marker, painted when another point was passed; the marker is moved at every frame, outside React. */
function Way({ follower, athleteId, name }: { follower: Follower; athleteId: string; name: string }) {
  const [line, setLine] = useState<Line>({ lat: [], lon: [] });
  const marker = useRef<HTMLDivElement>(null);
  const tail = useRef<SVGLineElement>(null);
  const scale = useRef<Scale | null>(null);
  useEffect(() => {
    let frame = 0;
    let painted: { of: unknown; n: number; first: number } = { of: null, n: 0, first: 0 };
    let end: { lat: number; lon: number } | undefined;
    const draw = () => {
      frame = requestAnimationFrame(draw);
      const place = follower.place();
      const { playback } = follower;
      if (painted.of !== playback || painted.n !== playback.passedCount) {
        const { behind } = playback;
        end = behind.at(-1);
        painted = { of: playback, n: behind.length, first: 0 };
        setLine({ lat: behind.map((p) => p.lat), lon: behind.map((p) => p.lon) });
      }
      const element = marker.current!;
      element.hidden = !place || !scale.current;
      if (!place || !scale.current) return;
      const [x, y] = [scale.current.x(place.lon), scale.current.y(place.lat)];
      element.style.transform = `translate(${x}px, ${y}px)`;
      element.dataset.lat = String(place.lat);
      element.dataset.lon = String(place.lon);
      if (!end) return;
      for (const [name, value] of [["x1", scale.current.x(end.lon)], ["y1", scale.current.y(end.lat)], ["x2", x], ["y2", y]] as const) tail.current!.setAttribute(name, String(value));
    };
    draw();
    return () => cancelAnimationFrame(frame);
  }, [follower]);
  return (
    <Sheet line={line} version={line} paint={paintOf(athleteId)} label={`Where ${isolated(name)} has been`} testId="way" className="-mx-4 -mt-4 h-[52vh] min-h-64 border-b bg-card sm:mx-0 sm:mt-0 sm:border md:h-[min(72vh,42rem)]">
      {(s) => {
        scale.current = s;
        return (
          <>
            <svg aria-hidden className="pointer-events-none absolute inset-0 size-full"><line ref={tail} stroke={paintOf(athleteId)} strokeWidth="5" strokeLinecap="round" /></svg>
            <div ref={marker} hidden data-testid="marker" className="absolute -top-3 -left-3 size-6 rounded-full border-4 border-card" style={{ background: paintOf(athleteId), boxShadow: "0 0 0 2px var(--text)" }} />
          </>
        );
      }}
    </Sheet>
  );
}
