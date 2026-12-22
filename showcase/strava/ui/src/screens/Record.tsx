import { useMemo, useState, type ReactNode } from "react";
import { cn } from "@/lib/utils";
import { focusRing, Link, Mark, Name, Notice, Figure, paintOf, Problems, textLink } from "../app/components";
import { useApp, useNames, useTitle } from "../app/context";
import { keep, kept } from "../app/keep";
import { recorder, setSimulates, simulates, useRecorder, useTicking } from "../app/recording";
import { Sheet } from "../app/Sheet";
import { activityPath } from "../logic/address";
import { clock, kilometres, noun, speed, spokenTime, timeOfDay, when } from "../logic/format";
import { breaksOf } from "../logic/geometry";
import { startOf } from "../recorder/activityId";
import type { Kept, View } from "../recorder/recorder";
import type { Recording } from "../recorder/recording";
import type { ActivityType } from "../recorder/types";

/** The recorder, as this phone has it: nothing on this screen needs a signal. */
export function Record() {
  const { me } = useApp();
  const view = useRecorder();
  const { phase, recording } = view;
  useTitle(recording ? `Out on a ${noun(recording.type)}` : "Record");
  return (
    <div data-testid="recorder" data-state={phase === "ready" ? (recording ? (recording.state === "FINISHED" ? "finishing" : recording.state) : "ready") : phase}>
      <h1 className="sr-only">Record</h1>
      {!window.isSecureContext ? <Notice tone="warn" testId="insecure">Recording needs a safe address: https, or localhost on this machine.</Notice>
        : phase === "elsewhere" ? <Elsewhere />
        : phase === "broken" ? <NoJournal why={view.broken} />
        : recording ? <Out recording={recording} view={view} /> : phase === "ready" ? <Ready me={me} view={view} /> : <p className="late py-8 text-muted-foreground">Looking at what is on this phone.</p>}
      {phase === "ready" && <Phone view={view} />}
    </div>
  );
}

/** What is really wrong, as far as the browser says. */
function NoJournal({ why }: { why: string | null }) {
  const says = why === "SecurityError" || why === "InvalidStateError" || why === "ReferenceError" || why === "TypeError" ? "This browser doesn't let Fellmark write anything down, so it can't record. A private window or blocked storage does this. Allow storage for this page."
    : why === "QuotaExceededError" ? "This phone's storage is full, so Fellmark can't record. Make some room."
    : `This phone can't read what it wrote down (${why ?? "no reason given"}). Until it can, Fellmark doesn't record, and rides that wait here aren't sent. Nothing was deleted.`;
  return <Notice tone="error" testId="no-journal">{says} This page tries again every few seconds.</Notice>;
}

const Elsewhere = () => (
  <section className="max-w-prose space-y-3 py-6">
    <h2 className="text-3xl font-bold tracking-tight">Another tab has the recorder</h2>
    <p className="text-lg text-muted-foreground">Fellmark is open in another tab of this browser. That one records, and saves what is on this phone. Close it, and this one takes over.</p>
  </section>
);

const big = cn(focusRing, "min-h-16 cursor-pointer rounded-2xl px-6 text-xl font-bold tracking-tight disabled:cursor-default disabled:opacity-50");
const solid = cn(big, "bg-primary text-primary-foreground hover:bg-primary/90");
const outlined = cn(big, "border-2 border-foreground bg-card hover:bg-muted");

function Ready({ me, view }: { me: string; view: View }) {
  const { meta } = useApp();
  const [type, setType] = useState<ActivityType>(() => kept<ActivityType>("type") ?? "RUN");
  const [share, setShare] = useState(() => kept<boolean>("share") === true);
  const [simulate, setSimulate] = useState(simulates);
  const [failed, setFailed] = useState(false);
  const start = async () => {
    void navigator.storage?.persist?.().catch(() => {}); // asks the browser not to clear the journal when space gets short
    if (!meta?.demo) setSimulates(false);
    setFailed(!(await recorder.start(me, type, share)));
  };
  return (
    <section className="mx-auto grid max-w-xl gap-5">
      <fieldset>
        <legend className="mb-3 text-3xl font-bold tracking-tight sm:text-4xl">What is it today?</legend>
        <div className="grid grid-cols-2 gap-3">
          {(["RUN", "RIDE"] as const).map((t) => (
            <label key={t} data-testid={`type-${t}`} className="group flex cursor-pointer flex-col justify-between gap-6 rounded-2xl border-2 border-border bg-card p-4 has-checked:border-foreground has-focus-visible:outline-3 has-focus-visible:outline-offset-2 has-focus-visible:outline-ring">
              <input type="radio" name="type" value={t} checked={type === t} onChange={() => (setType(t), keep("type", t))} className="sr-only" />
              <Stride ride={t === "RIDE"} on={type === t} paint={paintOf(me)} />
              <span className="text-2xl font-bold tracking-tight text-muted-foreground group-has-checked:text-foreground">{t === "RUN" ? "Run" : "Ride"}</span>
            </label>
          ))}
        </div>
      </fieldset>
      <div className="divide-y border-y">
        <Check testId="share" checked={share} onChange={(on) => (setShare(on), keep("share", on))} text="Share live" more="Friends can follow where you are, ten seconds behind." />
        {meta?.demo && <Check testId="simulate" checked={simulate} onChange={(on) => (setSimulate(on), setSimulates(on))} text="Simulate the way" more="For trying it at a desk: the page makes the positions up, instead of asking this device." />}
      </div>
      {failed && <Notice tone="error" testId="not-started">This phone couldn't write it down, so nothing has started. Is its storage full?</Notice>}
      <button type="button" data-testid="start" disabled={view.busy} onClick={() => void start()} className={cn(solid, "min-h-20 text-2xl")}>Start the {noun(type)}</button>
      <p className="text-sm text-muted-foreground">Everything is written down on this phone first. A browser stops recording once the screen is off, so keep this page in view.</p>
    </section>
  );
}

/** What a run and a ride leave behind at the same scale: short steps, or one long line. */
const Stride = ({ ride, on, paint }: { ride: boolean; on: boolean; paint: string }) => (
  <svg viewBox="0 0 120 34" className="h-9 w-full" preserveAspectRatio="xMinYMid meet" aria-hidden>
    <path d="M6 27C30 27 34 9 58 8s32 14 56 12" fill="none" stroke={on ? paint : "var(--text-muted)"} strokeWidth="7" strokeLinecap="round" strokeDasharray={ride ? undefined : "0.1 13"} />
  </svg>
);

const Check = ({ testId, checked, onChange, text, more }: { testId: string; checked: boolean; onChange: (on: boolean) => void; text: string; more: string }) => (
  <label className="flex cursor-pointer items-start gap-3 py-3">
    <input type="checkbox" data-testid={testId} checked={checked} onChange={(e) => onChange(e.target.checked)} className={cn(focusRing, "mt-0.5 size-5 shrink-0 accent-primary")} />
    <span><span className="block font-semibold">{text}</span><span className="block text-sm text-muted-foreground">{more}</span></span>
  </label>
);

function Out({ recording, view }: { recording: Recording; view: View }) {
  const { me } = useApp();
  const { version } = view;
  const { state, type, points, states, athleteId } = recording;
  useTicking(250, state === "RECORDING");
  const now = Date.now();
  const { distanceMeters, movingSeconds } = recording.figures(now);
  const pace = speed(type, distanceMeters, movingSeconds);
  // eslint-disable-next-line react-hooks/exhaustive-deps -- `version` stands for what is in `recording`
  const breaks = useMemo(() => breaksOf(points.at, states), [points, states, version]);
  const nameOf = useNames([athleteId]);
  const back = state !== "FINISHED" && now + 5000 < recording.lastAt;
  return (
    <section className="grid gap-x-10 gap-y-4 md:grid-cols-[1.35fr_1fr] md:items-start">
      <Sheet line={points} version={version} breaks={breaks} paint={paintOf(athleteId)} head testId="route-so-far" label={`The way so far, ${kilometres(distanceMeters)} km`} className="-mx-4 -mt-4 h-[38vh] min-h-56 border-b bg-card sm:mx-0 sm:mt-0 sm:border md:h-[min(68vh,40rem)]">
        {() => points.at.length === 0 && <p className="absolute inset-0 grid place-items-center px-8 text-center text-muted-foreground">{view.noPosition ? "" : "Looking for your position"}</p>}
      </Sheet>
      <div className="grid content-start gap-4">
        {athleteId !== me && <Notice testId="whose">This is <Name athlete={{ athleteId, name: nameOf(athleteId) }} className="font-semibold" />'s {noun(type)}. It goes on, and is saved as theirs, whoever is chosen at the top.</Notice>}
        <div>
          <p data-testid="distance" data-value={distanceMeters} className="text-[5.5rem] leading-[0.85] font-bold tracking-[-0.05em] whitespace-nowrap tabular-nums md:text-8xl">{kilometres(distanceMeters)}<span className="ml-2 text-2xl font-semibold tracking-normal text-muted-foreground">km</span></p>
          <dl className="mt-4 flex gap-10">
            <Figure testId="moving-time" data={movingSeconds} value={clock(movingSeconds)} label="Moving" />
            {pace && <Figure value={pace.value} unit={pace.unit} label={type === "RUN" ? "Pace" : "Speed"} />}
            {state === "PAUSED" && <p className="self-end text-2xl leading-tight font-semibold">Paused</p>}
          </dl>
          <p className="sr-only" role="status">{state === "PAUSED" ? `Paused after ${spokenTime(movingSeconds)}` : state === "RECORDING" ? "Recording" : "Finishing"}</p>
        </div>
        {view.notWritten && <Notice tone="error" testId="not-written">This {noun(type)} isn't safe: the phone can't write it down right now, so it is in this page only. Keep the page open until it is saved. Is the storage full?</Notice>}
        {back && <Notice tone="warn" testId="clock-back">This phone's clock was set back. Positions count again from {when(new Date(recording.lastAt).toISOString())} on.</Notice>}
        {view.noPosition === "not-allowed" ? <Notice tone="warn" testId="no-position">Fellmark may not see where you are. Allow it for this page in the browser's settings. The {noun(type)} goes on meanwhile.</Notice>
          : view.noPosition === "behind" && state === "RECORDING" ? !back && <Notice tone="warn" testId="no-position">The positions of this device carry a time from before you pressed the button, so they don't count. The {noun(type)} goes on, and the way once they have caught up.</Notice>
          : view.noPosition && state === "RECORDING" && <Notice tone="warn" testId="no-position">No position right now. The {noun(type)} goes on, and so does the way once there is one.</Notice>}
        {recording.share && view.friendsSee === false && <Notice tone="warn" testId="friends-cant-see-you">Friends can't see you right now. Everything is still recorded on this phone.</Notice>}
        {recording.share && view.friendsSee && <p className="text-sm text-muted-foreground">Friends can follow you.</p>}
        <div className="sticky bottom-[calc(var(--bar)+0.75rem)] grid grid-cols-2 gap-3 md:static">
          {state === "PAUSED" ? <button type="button" data-testid="resume" onClick={() => recorder.resume()} className={solid}>Go on</button>
            : <button type="button" data-testid="pause" disabled={view.busy} onClick={() => recorder.pause()} className={solid}>Pause</button>}
          <button type="button" data-testid="finish" disabled={view.busy} onClick={() => recorder.finish()} className={outlined}>Finish</button>
        </div>
      </div>
    </section>
  );
}

/** What isn't saved yet, or was just now. */
function Phone({ view }: { view: View }) {
  const { onPhone, saved, wasFull } = view;
  const nameOf = useNames(onPhone.map((i) => i.athleteId));
  if (!onPhone.length && !saved && !wasFull) return null;
  return (
    <section aria-label="On this phone" className="mx-auto mt-8 grid max-w-xl gap-3">
      {wasFull && <Notice testId="was-full">That was as much as one activity can hold, so Fellmark finished it. Start another to go on.</Notice>}
      {saved && (
        <Notice tone="ok" testId={`saved-${saved.activityId}`}>
          {saved.deleted ? "This one was deleted before, so it stays deleted." : <>Saved: a {noun(saved.type)} of {kilometres(saved.distanceMeters)} km. <Link to={activityPath(saved.athleteId, saved.activityId)} className={textLink}>Look at it</Link></>}
        </Notice>
      )}
      {onPhone.length > 0 && <ul className="divide-y border-y">{onPhone.map((item) => <Waiting key={item.activityId} item={item} name={nameOf(item.athleteId)} />)}</ul>}
    </section>
  );
}

function Waiting({ item, name }: { item: Kept; name: string }) {
  const { activityId, athleteId, type, status, refusal, onlyHere, queued, figures } = item;
  const started = startOf(activityId);
  const says: Record<Kept["status"], ReactNode> = { waiting: queued ? "On this phone, saved after the one before it." : "On this phone, waiting for signal.", saving: "On this phone, being saved.", refused: "Only on this phone: it was refused, and won't be sent again." };
  return (
    <li data-testid={`on-this-phone-${activityId}`} data-status={status} className="flex gap-3 py-3">
      <Mark athleteId={athleteId} />
      <div className="min-w-0 flex-1 space-y-1.5 text-sm">
        <p className="text-base font-semibold"><Name athlete={{ athleteId, name }} />, {noun(type)} of {new Intl.DateTimeFormat(undefined, { day: "numeric", month: "short" }).format(started)}, {timeOfDay(started)}
          {figures && <span className="font-normal text-muted-foreground tabular-nums"> · {kilometres(figures.distanceMeters)} km, {clock(figures.movingSeconds)}</span>}</p>
        <p role="status">{says[status]}</p>
        {refusal && <div data-testid="refusal" className="border-l-4 border-error/60 pl-3 [overflow-wrap:anywhere]">{refusal.detail}<Problems errors={refusal.errors} /></div>}
        {onlyHere && <p role="alert" className="font-semibold">The phone couldn't write it down, so it is in this page only. Keep this page open until it is saved, or save it as a file.</p>}
        {(status === "refused" || onlyHere) && <SaveAsFile activityId={activityId} />}
      </div>
    </li>
  );
}

function SaveAsFile({ activityId }: { activityId: string }) {
  const [failed, setFailed] = useState(false);
  const save = async () => {
    try {
      const url = URL.createObjectURL(new Blob([JSON.stringify(await recorder.file(activityId), null, 2)], { type: "application/json" }));
      const link = Object.assign(document.createElement("a"), { href: url, download: `fellmark-${activityId}.json` });
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 60_000);
      setFailed(false);
    } catch {
      setFailed(true);
    }
  };
  return <p><button type="button" data-testid="save-as-file" onClick={() => void save()} className={cn(textLink, focusRing, "cursor-pointer py-1")}>Save it as a file</button>{failed && <span role="alert"> This phone couldn't read it just now. Try again.</span>}</p>;
}
