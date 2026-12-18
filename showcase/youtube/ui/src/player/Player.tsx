import { useEffect, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { Maximize, Minimize, Pause, Play, RotateCcw, Volume2, VolumeX } from "lucide-react";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { focusRing, Failure, marks, Notice, Quiet, textLink } from "../app/components";
import { useApp, useFacts } from "../app/context";
import type { QualityName } from "../app/types";
import { clock, spoken } from "../logic/format";
import { CANT_LOAD, ELSEWHERE, NOT_SAVED, said } from "../logic/saying";
import { opening, Screening, type Choice, type ScreeningState } from "./screening";
import { QualityTrail, Swatch } from "./Trail";

const STEP = 5;

/** `children` is what stands above the picture, as wide as the player. */
export function Player({ clipId, title, poster, children }: { clipId: string; title: string; poster: string | null; children: ReactNode }) {
  const { client } = useApp();
  const frame = useRef<HTMLDivElement>(null);
  const video = useRef<HTMLVideoElement>(null);
  const screening = useRef<Screening | null>(null);
  const [state, setState] = useState<ScreeningState>(opening);
  const [picture] = useState(poster); // signed anew with every answer; the first will do

  useEffect(() => {
    setState(opening);
    const mine = new Screening(client, clipId, video.current!, setState);
    screening.current = mine;
    return () => mine.close();
  }, [client, clipId]);
  useFacts(state.facts);

  const { watch } = state;
  const act = () => screening.current!;
  const length = watch?.lengthSeconds ?? 0;
  const largest = watch?.qualities[0];
  const ratio = largest ? largest.width / largest.height : 16 / 9;

  if (state.missing) return <Quiet testId="not-found">There is no such clip, or it isn't ready yet.</Quiet>;
  if (state.unsupported) return <Notice tone="error" testId="unsupported">This browser can't play clips cut into pieces. A current Chrome, Edge, Firefox or Safari can.</Notice>;

  return (
    <div className="mx-auto space-y-4 [--room:max(16rem,calc(100svh-26rem))]" style={{ maxWidth: `max(44rem, calc(var(--room) * ${ratio}))` }}>
      {children}
      <div ref={frame} className="group/frame space-y-3 bg-background [&:fullscreen]:flex [&:fullscreen]:flex-col [&:fullscreen]:justify-center [&:fullscreen]:p-4">
        <div className="relative mx-auto w-full group-[:fullscreen]/frame:[--room:calc(100vh-9rem)]"
          style={{ aspectRatio: ratio, maxWidth: `calc(var(--room) * ${ratio})` }}>
          <video ref={video} data-testid="player" aria-label={title} poster={picture ?? undefined} playsInline preload="auto" onClick={() => act().toggle()} className="block size-full cursor-pointer rounded-sm bg-muted" />
          {state.needsClick && !state.cantLoad && (
            <button type="button" data-testid="play-now" onClick={() => act().toggle()} className="absolute inset-0 grid cursor-pointer place-items-center rounded-sm focus-visible:outline-3 focus-visible:-outline-offset-3 focus-visible:outline-ring">
              <span className="flex items-center gap-2 rounded-full bg-primary px-5 py-3 font-medium text-primary-foreground"><Play className="size-5" aria-hidden /> Play</span>
            </button>
          )}
          {state.waiting && state.playing && !state.cantLoad && <span role="status" className="absolute bottom-3 left-3 rounded-md bg-background/90 px-2 py-1 text-xs">Waiting for more of the clip…</span>}
        </div>

        {state.cantLoad && (
          <Notice tone="error" testId="cant-load" action={<Button size="sm" variant="outline" onClick={() => act().tryAgain()}>Try again</Button>}>
            {CANT_LOAD}{state.openError ? ` ${said(state.openError)}` : ""}
          </Notice>
        )}
        {state.superseded && (
          <Notice tone="info" testId="carried-on" action={<Button size="sm" data-testid="go-on-here" disabled={state.goingOn} onClick={() => void act().goOnHere()}>Go on here at {clock(state.superseded.position)}</Button>}>
            <span className="font-medium">{ELSEWHERE}.</span> This page no longer saves where you are.
            <Failure error={state.goOnError} />
          </Notice>
        )}
        {state.notSaved && !state.superseded && <Notice tone="warn" testId="position-not-saved">{NOT_SAVED}. The clip plays on.</Notice>}

        <div>
          <Timeline state={state} length={length} jump={(s) => act().jump(s)} jumpBy={(s) => act().jumpBy(s)} toggle={() => act().toggle()} />
          <div className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-2">
            <Button size="lg" className="w-24" data-testid="play-pause" onClick={() => act().toggle()}>
              {state.playing ? <><Pause aria-hidden /> Pause</> : state.ended ? <><RotateCcw aria-hidden /> Again</> : <><Play aria-hidden /> Play</>}
            </Button>
            <span data-testid="clock" className="w-24 text-sm tabular-nums">{clock(state.time)} <span className="text-muted-foreground">/ {length ? clock(length) : "–:––"}</span></span>
            <Button size="icon-lg" variant="ghost" aria-label={watch?.sound === false ? "this clip has no sound" : state.muted ? "turn the sound on" : "turn the sound off"} disabled={watch?.sound === false} onClick={() => act().mute()}>
              {state.muted || watch?.sound === false ? <VolumeX /> : <Volume2 />}
            </Button>
            <WholeScreen frame={frame} />
            <div className="sm:ml-auto">{watch && <QualityChoice names={watch.qualities.map((q) => q.name)} choice={state.choice} now={state.shown.quality} choose={(c) => act().choose(c)} />}</div>
          </div>
        </div>

        <p className="min-h-5 text-sm text-muted-foreground" data-testid="picked-up">
          {state.pickedUpAt !== null && <>Picked up at {clock(state.pickedUpAt)}. <button type="button" data-testid="start-over" className={cn(textLink, focusRing)} onClick={() => act().startOver()}>Start over</button></>}
          {state.offered !== null && <>You stopped at {clock(state.offered)}. <button type="button" data-testid="pick-up-now" className={cn(textLink, focusRing)} onClick={() => act().pickUp()}>Pick up there</button></>}
        </p>
      </div>
    </div>
  );
}

/** The ruler, the trail on it, and the hand that moves along: one thing to look at, and to drag. */
function Timeline({ state, length, jump, jumpBy, toggle }: { state: ScreeningState; length: number; jump: (seconds: number) => void; jumpBy: (seconds: number) => void; toggle: () => void }) {
  const [held, setHeld] = useState<number | null>(null); // while it is being dragged
  const dragging = useRef(false);
  const at = held ?? state.time;
  const [small, large] = marks(length || 1);
  const ticks = length ? Array.from({ length: Math.floor(length / small) + 1 }, (_, i) => i * small) : [];
  const labelled = ticks.filter((t) => t % large === 0 && t < length * 0.97);
  const where = (s: number) => `${length ? (100 * s) / length : 0}%`;
  const keys = (e: KeyboardEvent) => {
    const by = { ArrowLeft: -STEP, ArrowDown: -STEP, ArrowRight: STEP, ArrowUp: STEP, PageDown: -30, PageUp: 30 }[e.key];
    if (by) jumpBy(by);
    else if (e.key === "Home" || e.key === "End") jump(e.key === "Home" ? 0 : length);
    else if (e.key === " ") toggle();
    else return;
    e.preventDefault();
  };
  const letGo = () => {
    if (held !== null) jump(held);
    dragging.current = false;
    setHeld(null);
  };
  // Assistive technology moves the value without a pointer or a key.
  const moved = (to: number) => (dragging.current ? setHeld(to) : jump(to));
  return (
    <div className="relative h-[4.75rem] select-none">
      <div aria-hidden className="absolute inset-x-0 top-0 h-6 text-foreground/60">
        {labelled.map((t) => <span key={t} className="absolute top-0 text-xs text-muted-foreground tabular-nums" style={{ left: where(t) }}>{clock(t)}</span>)}
        <svg viewBox="0 0 1000 8" preserveAspectRatio="none" className="absolute inset-x-0 bottom-0 h-2 w-full overflow-visible" stroke="currentColor">
          <path vectorEffect="non-scaling-stroke" d={ticks.map((t) => `M${((1000 * t) / length).toFixed(2)} 8V${t % large === 0 ? 0 : 4}`).join("")} />
        </svg>
      </div>
      <div className="absolute inset-x-0 top-6 bottom-0">
        <div className="absolute inset-x-0 top-0 h-7 bg-muted" />
        <div className="absolute top-7 h-0.5 bg-foreground/40" style={{ left: where(at), width: where(Math.min(state.ahead, length - at)) }} />
        {length > 0 && <QualityTrail trail={state.shown.trail} length={length} />}
        <div aria-hidden className="absolute -top-2 h-10 w-0.5 -translate-x-1/2 bg-foreground" style={{ left: where(at) }}><span className="absolute -top-1 left-1/2 size-2.5 -translate-x-1/2 rotate-45 rounded-[2px] bg-foreground" /></div>
        <input type="range" min={0} max={length || 1} step={0.1} value={at} disabled={!length} aria-label="Where in the clip" aria-valuetext={`${spoken(at)} of ${spoken(length)}`} data-testid="timeline"
          className="absolute inset-x-0 -top-2 h-10 w-full cursor-pointer opacity-0" onKeyDown={keys}
          onChange={(e) => moved(Number(e.target.value))} onPointerDown={() => (dragging.current = true)} onPointerUp={letGo} onPointerCancel={() => ((dragging.current = false), setHeld(null))} onBlur={letGo} />
        <span className="pointer-events-none absolute -inset-x-1 -top-2.5 h-11 rounded-md outline-2 outline-transparent [input:focus-visible+&]:outline-ring" />
      </div>
    </div>
  );
}

/** Automatic or fixed; the same marks as on the trail, so it is the trail's legend as well. */
function QualityChoice({ names, choice, now, choose }: { names: QualityName[]; choice: Choice; now: string | null; choose: (choice: Choice) => void }) {
  return (
    <fieldset data-testid="quality-choice" data-choice={choice} className="flex flex-wrap items-center gap-1 text-sm">
      <legend className="sr-only">Quality</legend>
      {(["auto", ...names] as Choice[]).map((c) => (
        <label key={c} className={cn("flex cursor-pointer items-center gap-1.5 rounded-md border border-transparent px-2 py-1.5 has-focus-visible:outline-2 has-focus-visible:outline-ring", choice === c ? "border-foreground/60 font-medium" : "text-muted-foreground hover:text-foreground")}>
          <input type="radio" name="quality" value={c} checked={choice === c} onChange={() => choose(c)} className="sr-only" />
          {c === "auto" ? <>Automatic{choice === "auto" && now ? <span className="font-normal text-muted-foreground">({now})</span> : null}</> : <><Swatch quality={c} /> {c}</>}
        </label>
      ))}
    </fieldset>
  );
}

function WholeScreen({ frame }: { frame: React.RefObject<HTMLDivElement | null> }) {
  const [on, setOn] = useState(false);
  useEffect(() => {
    const changed = () => setOn(document.fullscreenElement !== null);
    document.addEventListener("fullscreenchange", changed);
    return () => document.removeEventListener("fullscreenchange", changed);
  }, []);
  if (!document.fullscreenEnabled) return null;
  return (
    <Button size="icon-lg" variant="ghost" aria-label={on ? "leave the whole screen" : "use the whole screen"} onClick={() => void (on ? document.exitFullscreen() : frame.current?.requestFullscreen())}>
      {on ? <Minimize /> : <Maximize />}
    </Button>
  );
}
