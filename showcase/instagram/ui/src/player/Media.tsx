import { useEffect, useId, useRef, useState, useSyncExternalStore } from "react";
import { Pause, Play, RotateCcw, Volume2, VolumeX } from "lucide-react";
import { cn } from "@/lib/utils";
import { focusRing } from "../app/components";
import type { Post } from "../app/types";
import { clock } from "../logic/format";
import { frame, IN_THE_FEED, srcSet } from "../logic/picture";
import { Player, resting } from "./player";
import { lookSoon, sound, stage } from "./stage";

/** A picture that couldn't be had is asked for again after so long, while it is near the window. */
const AGAIN_MS = [2_000, 5_000, 15_000, 30_000];

/**
 * A post's picture in the size the browser chooses, in room that is kept for it: its preview, blurred, until it is there. So
 * nothing moves and nothing is blank.
 */
export function Photo({ post, alt, sizes = IN_THE_FEED, first = false, fill = false }: { post: Post; alt: string; sizes?: string; /** The first on the page isn't put off. */ first?: boolean; /** It fills its room, cut at the sides. */ fill?: boolean }) {
  const [there, setThere] = useState(false);
  const [tries, setTries] = useState(0);
  const [failed, setFailed] = useState(false);
  const img = useRef<HTMLImageElement>(null);
  useEffect(() => {
    if (img.current?.complete && img.current.naturalWidth) setThere(true);
  }, [tries]);
  useEffect(() => {
    if (!failed) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const again = () => {
      if (document.hidden) return; // it is asked for when the tab is shown
      setFailed(false);
      setTries((n) => n + 1);
    };
    const plan = () => (timer = setTimeout(again, AGAIN_MS[Math.min(tries, AGAIN_MS.length - 1)]));
    const shown = () => {
      clearTimeout(timer);
      if (!document.hidden) again();
    };
    plan();
    document.addEventListener("visibilitychange", shown);
    window.addEventListener("online", again);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", shown);
      window.removeEventListener("online", again);
    };
  }, [failed, tries]);
  const largest = post.pictures.at(-1)!;
  const fit = fill ? "object-cover" : "object-contain";
  return (
    <>
      {!there && <img src={post.preview} alt="" aria-hidden className={cn("absolute -top-8 -left-8 h-[calc(100%+4rem)] w-[calc(100%+4rem)] max-w-none blur-lg", fit)} />}
      <picture key={tries} className="contents">
        <source type="image/webp" srcSet={srcSet(post.pictures, "webpUrl")} sizes={sizes} />
        <img ref={img} data-testid="picture" data-there={there} src={largest.jpegUrl} srcSet={srcSet(post.pictures, "jpegUrl")} sizes={sizes} alt={alt} width={post.width} height={post.height}
          loading={first ? "eager" : "lazy"} fetchPriority={first ? "high" : "auto"} decoding="async" onLoad={() => setThere(true)} onError={() => setFailed(true)}
          className={cn("relative size-full text-transparent", fit, there ? "opacity-100 transition-opacity duration-200" : "opacity-0")} />
      </picture>
    </>
  );
}

export const Framed = ({ post, children }: { post: Post; children: React.ReactNode }) => <div className="relative w-full overflow-hidden bg-muted" style={{ aspectRatio: frame(post) }}>{children}</div>;

const onPicture = cn(focusRing, "absolute grid cursor-pointer place-items-center rounded-full bg-black/60 text-white hover:bg-black/80 focus-visible:outline-white");

/** A post's video over its still. The stage says when it plays. */
export function Clip({ post, by, first }: { post: Post; by: string; first?: boolean }) {
  const id = useId();
  const room = useRef<HTMLDivElement>(null);
  const element = useRef<HTMLVideoElement>(null);
  const [state, setState] = useState(resting);
  const on = useSyncExternalStore(sound.subscribe, () => sound.on);
  const { playlistUrl, seconds, sound: hasSound } = post.video!;
  useEffect(() => {
    const player = new Player(element.current!, playlistUrl, setState, () => stage.over(id));
    const leave = stage.enter(id, { where: () => room.current!.getBoundingClientRect(), play: player.play, pause: player.pause, release: () => player.release() });
    lookSoon();
    return () => {
      leave();
      player.close();
    };
  }, [id, playlistUrl]);
  useEffect(() => void (element.current!.muted = !on), [on]);
  const busy = state.playing || state.waiting;
  const turn = () => stage.byHand(id, !busy);
  return (
    <div ref={room} className="absolute inset-0">
      <Photo post={post} alt={`Still of ${by}'s video`} first={first} />
      <video ref={element} data-testid="video" data-playing={state.playing} playsInline muted disablePictureInPicture tabIndex={-1} aria-label={`${by}'s video`} className={cn("absolute inset-0 size-full object-contain", !state.shown && "opacity-0")} />
      {/* The whole picture is the button; the round one below says so and can be reached by keyboard. */}
      <div aria-hidden onClick={turn} className="absolute inset-0 cursor-pointer" />
      <button type="button" data-testid="play" onClick={turn} aria-label={busy ? `Pause ${by}'s video` : state.ended ? `Play ${by}'s video again` : `Play ${by}'s video`}
        className={cn(onPicture, busy ? "bottom-3 left-3 size-10" : "top-1/2 left-1/2 size-16 -translate-1/2")}>
        {busy ? <Pause className="size-4 fill-current" aria-hidden /> : state.ended ? <RotateCcw className="size-7" aria-hidden /> : <Play className="ml-1 size-7 fill-current" aria-hidden />}
      </button>
      <div className="absolute right-3 bottom-3 flex items-center gap-2">
        {state.failed && <span role="status" data-testid="video-failed" className="rounded-full bg-black/60 px-3 py-2 text-sm text-white">The video can't be loaded right now</span>}
        {state.waiting && <span className="late rounded-full bg-black/60 px-3 py-2 text-sm text-white">Loading</span>}
        <span data-testid="time-left" className="rounded-full bg-black/60 px-3 py-2 text-sm text-white tabular-nums">{clock(Math.max(0, seconds - (state.ended ? 0 : state.time)))}</span>
        {hasSound && (
          <button type="button" data-testid="sound" aria-pressed={on} aria-label="Sound" onClick={() => sound.turn(!on)} className={cn(onPicture, "static size-10")}>
            {on ? <Volume2 className="size-5" aria-hidden /> : <VolumeX className="size-5" aria-hidden />}
          </button>
        )}
      </div>
    </div>
  );
}
