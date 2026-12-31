import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { ExternalLink } from "lucide-react";
import { cn } from "@/lib/utils";
import { CityMap, type At } from "../map/CityMap";
import { Destination, Lane, Pickup } from "../map/marks";
import { ApiError } from "../logic/apiError";
import { clock, secondsLeft, several } from "../logic/format";
import { eastward, rounded, type Place, type View } from "../logic/geo";
import { distance, whereabouts } from "../logic/names";
import { Failure, focusRing, Kerb, Notice, Quiet, Stone, textLink, type Painted } from "../app/components";
import { useApp, useFacts, useSearchLink, useTitle } from "../app/context";
import { POLL_MS, useAction, useLive, useTicking, type Live } from "../app/live";
import { startingAt } from "../app/route";
import type { City, FreeDrivers, Outcome, Region, RideStatus, Search, Searches, SearchOffer } from "../app/types";

const always = () => POLL_MS;

export function Dispatch() {
  useTitle("Dispatch");
  const start = useMemo(startingAt, []);
  // A region is about 17 km wide: with 20 km in sight there is always a border on the map.
  const [middle, setMiddle] = useState<{ centre: Place; radius: number }>({ centre: start, radius: 10_000 });
  const [picked, setPicked] = useState<string | null>(null);
  const searches = useLive<Searches>("/api/dispatch/rides?limit=100", always);
  const drivers = useLive<FreeDrivers>(`/api/dispatch/drivers?lat=${middle.centre.lat}&lng=${middle.centre.lng}&radiusMetres=${middle.radius}`, always, true);
  useFacts(drivers.data?.facts ?? []);

  // Once the map lies still: what is seen of it is what is asked for.
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  useEffect(() => () => clearTimeout(timer.current), []);
  const seen = useCallback((view: View, width: number, height: number) => {
    clearTimeout(timer.current);
    const radius = Math.round(Math.min(50_000, Math.max(1_000, (Math.hypot(width, height) / 2) * view.metresPerPixel)));
    timer.current = setTimeout(() => setMiddle({ centre: rounded(view.centre), radius }), 300);
  }, []);

  const shown = searches.data?.items.find((s) => s.ride.rideId === picked)?.ride ?? null;
  return (
    <div className="flex flex-col md:h-(--room) md:flex-row">
      <div className="flex min-w-0 flex-col md:flex-1 md:overflow-y-auto">
        <CityMap label="Free drivers and the regions they are in." start={start} across={20_000} wide fitKey={shown?.rideId} places={shown ? [shown.pickup, shown.destination] : []} pins={[...(drivers.data?.regions ?? []).map(middleOf), ...(shown ? [shown.pickup, shown.destination] : [])]} onView={seen} className="h-[42dvh] min-h-64 md:h-auto md:flex-1 md:shrink-0">
          {(at) => (
            <>
              {drivers.data?.regions.map((r) => <RegionMark key={r.region} at={at} region={r} />)}
              {drivers.data?.drivers.map(({ driverId, position }) => {
                const [x, y] = at(position);
                return <g key={driverId} data-testid={`map-driver-${driverId}`} data-lat={position.lat} data-lng={position.lng}><title>{driverId}, free</title><rect x={x - 3.5} y={y - 5.5} width="7" height="11" rx="2" fill="var(--paint)" stroke="var(--asphalt)" strokeWidth="1.5" /></g>;
              })}
              {shown && <><Lane at={at} from={shown.pickup} to={shown.destination} /><Destination at={at} place={shown.destination} /><Pickup at={at} place={shown.pickup} word={`${shown.riderName}'s pickup`} /></>}
            </>
          )}
        </CityMap>
        <div className="space-y-4 border-t-4 border-stone bg-card px-4 py-4 sm:px-6">
          {drivers.error ? <Notice tone="error" testId="drivers-unavailable">{drivers.error instanceof ApiError && drivers.error.code === "positions-unavailable" ? "We can't say where drivers are right now." : "The drivers' places aren't answering."} What the map shows may be old.</Notice>
            : <p data-testid="free-drivers">{drivers.data ? <><strong>{several(drivers.data.drivers.length, "free driver")}</strong> on this map, in {several(drivers.data.regions.length, "region")}. Who is on a ride is in the list.</> : "Looking for drivers."}</p>}
          <CityControls around={middle.centre} />
        </div>
      </div>
      <SearchList searches={searches} picked={picked} pick={(id) => setPicked(id === picked ? null : id)} />
    </div>
  );
}

/** The middle of the corners, across the date line too. */
const middleOf = ({ border }: Region): Place => ({
  lat: border.reduce((sum, p) => sum + p.lat, 0) / border.length,
  lng: border[0].lng + border.reduce((sum, p) => sum + eastward(border[0].lng, p.lng), 0) / border.length,
});

function RegionMark({ at, region: r }: { at: At; region: Region }) {
  const { region, shard, border } = r;
  const corners = border.map(at);
  const [x, y] = at(middleOf(r));
  return (
    <g data-testid={`region-${region}`} data-shard={shard}>
      <polygon points={corners.map((c) => c.join(",")).join(" ")} fill={`var(--shard-${shard})`} fillOpacity="0.13" stroke={`var(--shard-${shard})`} strokeWidth="2" strokeLinejoin="round" />
      <text x={x} y={y} textAnchor="middle" className="font-sign" fontSize="15" fill={`var(--shard-${shard})`} stroke="var(--asphalt)" strokeWidth="4" paintOrder="stroke">shard {shard + 1}<tspan x={x} dy="16" fontSize="12">{region.slice(0, 9)}</tspan></text>
    </g>
  );
}

// ── The city: a stand-in for everybody else ──

function CityControls({ around }: { around: Place }) {
  const { client } = useApp();
  const live = useLive<City>("/api/city", always);
  const { data: city, error } = live;
  const { busy, error: wrong, run } = useAction();
  const [form, setForm] = useState({ count: 150, radiusMetres: 1500, silentPercent: 20, riders: 100 });
  const number = (name: keyof typeof form, label: string, min: number, max: number) => (
    <label className="block text-sm">{label}
      <input type="number" data-testid={`city-${name}`} min={min} max={max} value={Number.isNaN(form[name]) ? "" : form[name]} onChange={(e) => setForm({ ...form, [name]: e.target.valueAsNumber })} className={cn(focusRing, "mt-0.5 block h-10 w-24 rounded border-2 border-input bg-card px-2 text-base tabular-nums")} />
    </label>
  );
  const act = (method: string, path: string, body?: unknown) => () => void run(async () => {
    await client.call(method, path, body);
    await live.reload();
  });
  const at = rounded(around);
  const off = !city || !!error;
  return (
    <details open className="group">
      <summary className={cn(focusRing, "cursor-pointer font-semibold")}>The rest of the city <span className="font-normal text-muted-foreground">(simulated, not part of Kerbline)</span></summary>
      <div className="mt-3 space-y-4">
        {error ? <Notice tone="error" testId="city-not-answering">The city isn't answering.</Notice>
          : <p data-testid="city" data-ready={city?.ready} data-on-duty={city?.drivers.onDuty} className="text-sm">{!city ? "Asking the city." : !city.ready ? "The city is getting ready." : city.drivers.onDuty === 0 ? "None of the city's drivers is on duty." : `${several(city.drivers.onDuty, "driver")} on duty, ${city.drivers.silent} of them never answer, ${city.drivers.onRide} on a ride.`}</p>}
        <div className="flex flex-wrap items-end gap-3">
          {number("count", "Drivers", 1, 200)}{number("radiusMetres", "Within, metres", 1, 10_000)}{number("silentPercent", "Silent, %", 0, 100)}
          <Stone data-testid="send-drivers" disabled={off} busy={busy} onClick={act("POST", "/api/city/drivers", { count: form.count, around: at, radiusMetres: form.radiusMetres, silentPercent: form.silentPercent })}>Send drivers here</Stone>
          <Stone data-testid="drivers-home" disabled={off} busy={busy} onClick={act("DELETE", "/api/city/drivers")}>Send them home</Stone>
        </div>
        <div className="flex flex-wrap items-end gap-3">
          {number("riders", "Riders", 1, 200)}
          <Stone data-testid="concert" disabled={off} busy={busy} onClick={act("POST", "/api/city/concert", { riders: form.riders, at })}>The concert is over</Stone>
          <Partner name="The maps" says={["answer", "refuse everything"]} testId="maps-switch" answering={city?.partners.maps} disabled={off || busy} set={(answering) => act("PUT", "/api/city/partners/maps", { answering })()} />
          <Partner name="The push provider" says={["answers", "refuses everything"]} testId="push-switch" answering={city?.partners.push} disabled={off || busy} set={(answering) => act("PUT", "/api/city/partners/push", { answering })()} />
        </div>
        {city?.concert && <ConcertNow concert={city.concert} />}
        <Failure error={wrong} testId="city-failure" />
      </div>
    </details>
  );
}

function Partner({ name, says, testId, answering = true, disabled, set }: { name: string; says: [string, string]; testId: string; answering?: boolean; disabled: boolean; set: (answering: boolean) => void }) {
  return (
    <button type="button" role="switch" aria-checked={answering} aria-label={`${name} ${says[0]}`} data-testid={testId} disabled={disabled} onClick={() => set(!answering)} className={cn(focusRing, "flex min-h-12 cursor-pointer items-center gap-2.5 rounded px-1 text-left disabled:cursor-default disabled:opacity-55")}>
      <span aria-hidden className={cn("relative h-6 w-11 rounded-sm border-2", answering ? "border-paint-front bg-paint" : "border-input bg-stone")}><span className={cn("absolute top-0.5 size-4 rounded-[2px] bg-[#1c262d] transition-[left]", answering ? "left-[1.375rem]" : "left-0.5", !answering && "dark:bg-[#e9eff1]")} /></span>
      <span className="text-sm leading-tight">{name}<br /><strong className={answering ? "text-ok" : "text-error"}>{says[answering ? 0 : 1]}</strong></span>
    </button>
  );
}

function ConcertNow({ concert: c }: { concert: NonNullable<City["concert"]> }) {
  const open = c.riders - c.matched - c.nobody - c.failed;
  const parts: Painted[] = [
    { from: 0, to: c.matched, colour: "var(--ok)" },
    { from: c.matched, to: c.matched + c.nobody, colour: "var(--warn)" },
    { from: c.matched + c.nobody, to: c.matched + c.nobody + c.failed, colour: "var(--error)" },
  ];
  return (
    <div data-testid="concert-now" data-settled={c.settledAt !== null} className="space-y-1.5 text-sm">
      <p>{!c.startedAt ? `${several(c.riders, "rider")} are getting their prices. Then all of them ask at the same moment.` : `${several(c.riders, "rider")} asked at ${clock(c.startedAt, true)}: ${c.matched} matched, ${c.nobody} told that nobody was found${c.failed ? `, ${c.failed} without a ride after every try` : ""}${open > 0 ? `, ${open} still looking` : ""}.`}</p>
      <Kerb stones={c.riders} painted={parts} className="rounded-sm" />
    </div>
  );
}

// ── The searches ──

const STATUS: Record<RideStatus, { word: string; tone: string }> = {
  MATCHING: { word: "Looking", tone: "text-info" }, MATCHED: { word: "Matched", tone: "text-ok" }, PICKED_UP: { word: "In the car", tone: "text-ok" },
  COMPLETED: { word: "Arrived", tone: "text-ok" }, CANCELLED: { word: "Cancelled", tone: "text-error" }, NO_DRIVERS: { word: "Nobody found", tone: "text-warn" },
};
const OUTCOME: Record<Outcome, { word: string; colour: string }> = {
  OPEN: { word: "has the offer", colour: "var(--paint)" }, ACCEPTED: { word: "accepted", colour: "var(--ok)" }, DECLINED: { word: "said no", colour: "var(--error)" }, EXPIRED: { word: "didn't answer", colour: "var(--pending)" }, WITHDRAWN: { word: "offer withdrawn", colour: "var(--info)" },
};

function SearchList({ searches, picked, pick }: { searches: Live<Searches>; picked: string | null; pick: (rideId: string) => void }) {
  const items = searches.data?.items ?? [];
  const looking = items.filter((s) => s.ride.status === "MATCHING").length;
  return (
    <section className="min-w-0 border-border bg-background px-4 py-5 sm:px-6 md:w-[26rem] md:shrink-0 md:overflow-y-auto md:border-l-2 lg:w-[32rem]">
      <h1 className="font-sign text-3xl leading-none">Searches</h1>
      {!!searches.error && <div className="mt-3"><Notice tone="error" testId="not-answering">Kerbline isn't answering. What is below may be old.</Notice></div>}
      {searches.data && <p className="mt-2 text-sm text-muted-foreground">{items.length === 0 ? "" : `The latest ${items.length}, ${looking} still looking. Each kerb is the minute of its search, a stone a second.`}</p>}
      {!searches.data && !searches.error && <Quiet className="late">Getting the searches.</Quiet>}
      {searches.data && items.length === 0 && <Quiet testId="no-searches">Nobody has asked for a ride yet. Send some drivers out and let the concert end.</Quiet>}
      <ul className="mt-4 space-y-5">
        {items.map((s) => <SearchRow key={s.ride.rideId} search={s} serverTime={searches.data!.serverTime} heardAt={searches.at} picked={picked === s.ride.rideId} pick={pick} />)}
      </ul>
    </section>
  );
}

function SearchRow({ search: { ride, offers }, serverTime, heardAt, picked, pick }: { search: Search; serverTime: string; heardAt: number; picked: boolean; pick: (rideId: string) => void }) {
  const link = useSearchLink()(ride.rideId);
  const live = ride.status === "MATCHING";
  useTicking(1000, live);
  const { word, tone } = STATUS[ride.status];
  const began = Date.parse(ride.requestedAt);
  const second = (iso: string) => (Date.parse(iso) - began) / 1000;
  const now = Date.parse(serverTime) + performance.now() - heardAt;
  const ended = live ? (now - began) / 1000 : second(ride.matchedAt ?? ride.endedAt ?? ride.matchBy);
  const until = (o: SearchOffer) => (o.answeredAt ? second(o.answeredAt) : Math.min(second(o.expiresAt), Math.max(ended, second(o.offeredAt) + 1)));
  const kerb: Painted[] = offers.map((o) => ({ from: second(o.offeredAt), to: Math.max(until(o), second(o.offeredAt) + 1), colour: OUTCOME[o.outcome].colour, title: `${o.driverName} ${OUTCOME[o.outcome].word}` }));
  return (
    <li data-testid={`search-${ride.rideId}`} data-status={ride.status} className={cn("rounded bg-card px-3 py-3", picked && "outline-3 outline-foreground")}>
      <div className="flex items-baseline justify-between gap-3">
        <h2 className="min-w-0 truncate font-semibold">{ride.riderName} <span className={cn("font-semibold", tone)}>{word}</span></h2>
        <p className="flex shrink-0 gap-3 text-sm text-muted-foreground tabular-nums"><span>{live ? `${secondsLeft(Date.parse(ride.matchBy) - now)} s left` : ride.matchedAt ? `after ${Math.max(0, Math.round(ended))} s` : ""}</span><span>{clock(ride.requestedAt, true)}</span></p>
      </div>
      <Kerb stones={60} painted={kerb} className="mt-2 h-3" />
      {offers.length > 0 ? (
        <ol className="mt-2 space-y-0.5 text-sm">
          {offers.map((o) => (
            <li key={o.offerId} data-testid={`search-offer-${o.offerId}`} data-driver={o.driverId} data-outcome={o.outcome} className="flex items-baseline gap-2">
              <span aria-hidden className="size-2.5 shrink-0 translate-y-px rounded-[2px]" style={{ background: OUTCOME[o.outcome].colour }} />
              <span className="min-w-0 flex-1 truncate">{o.driverName} {OUTCOME[o.outcome].word}{o.answeredAt && o.outcome !== "WITHDRAWN" ? ` after ${Math.max(0, Math.round((Date.parse(o.answeredAt) - Date.parse(o.offeredAt)) / 1000))} s` : ""}</span>
              <span className="shrink-0 text-muted-foreground tabular-nums">{o.metres !== null && distance(o.metres)}</span>
            </li>
          ))}
        </ol>
      ) : <p className="mt-2 text-sm text-muted-foreground">Nobody asked{live ? " yet" : ""}.</p>}
      <p className="mt-2 flex flex-wrap items-baseline gap-x-4 gap-y-1 text-sm">
        <button type="button" aria-pressed={picked} onClick={() => pick(ride.rideId)} className={cn(focusRing, textLink, "cursor-pointer")}>{picked ? "Take it off the map" : "Show on the map"}</button>
        {link && <a href={link} target="_blank" rel="noreferrer" className={cn(focusRing, textLink)}>In Temporal <ExternalLink className="inline size-3" aria-hidden /></a>}
        <span className="text-muted-foreground">{whereabouts(ride.pickup)}</span>
      </p>
    </li>
  );
}
