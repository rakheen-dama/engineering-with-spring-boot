import { useEffect, useLayoutEffect, useRef, useSyncExternalStore } from "react";
import { ArrowUp, LoaderCircle } from "lucide-react";
import { Button, focusRing, Near, Notice, Quiet } from "../app/components";
import { useApp, useFacts, useTitle } from "../app/context";
import { FEED_EVERY_MS, useRepeat } from "../app/live";
import { placeOn } from "../app/route";
import { several } from "../logic/format";
import { cn } from "@/lib/utils";
import { lookSoon } from "../player/stage";
import { Listed } from "./People";
import { PostView } from "./PostView";

const MISSING = "Some posts are missing right now.";

export function Feed() {
  useTitle("Feed");
  const { feed } = useApp().session;
  const state = useSyncExternalStore(feed.subscribe, feed.snapshot);
  const posts = feed.visible();
  const top = useRef<HTMLDivElement>(null);
  useRepeat(() => feed.look(), () => FEED_EVERY_MS, "feed");
  useLayoutEffect(() => void window.scrollTo(0, placeOn("/")), []);
  useEffect(lookSoon, [posts]);
  useFacts(state.facts);

  const show = async () => {
    await feed.reload();
    if (feed.state.error || !top.current) return; // it failed, or they have left the feed
    window.scrollTo(0, 0);
    top.current.focus({ preventScroll: true });
  };
  // With nothing but the first page to ask for, it is what pressing a notice does.
  const again = <Button className="min-h-10" busy={state.loading || state.tail === "loading"} onClick={() => void (state.tail === "failed" || state.gapAfter !== null ? feed.tryAgain() : show())}>Try again</Button>;
  const { notice, tail } = state;
  const partial = state.partial && notice?.kind !== "changed";
  const empty = posts.length === 0;
  const whole = state.gapAfter === null && !state.partial;
  const notAnswering = (Boolean(state.error) || state.away) && (
    <Notice tone="warn" testId="not-answering" className={cn(!empty && "pointer-events-auto w-full shadow-lg shadow-black/25")} action={<Button className="min-h-10" busy={state.loading} onClick={() => void (state.error ? show() : feed.look())}>Try again</Button>}>
      Your feed isn't answering. {empty ? "We keep asking." : "These are the posts it had."}
    </Notice>
  );
  const gap = state.gapAfter === null ? -1 : posts.findLastIndex((p) => p.id >= state.gapAfter!);

  return (
    <div className="mx-auto w-full max-w-[680px] pb-16 min-[720px]:pt-8">
      <h1 className="sr-only">Feed</h1>
      {/* Over the pictures, so that nothing moves when it comes. */}
      <div role="status" className="pointer-events-none sticky top-[calc(var(--top)+0.75rem)] z-20 flex h-0 flex-col items-center gap-2 px-4 min-[720px]:px-0">
        {notice && (
          <button type="button" onClick={() => void (state.loading || show())} aria-busy={state.loading || undefined} aria-disabled={state.loading || undefined} {...(notice.kind === "new" ? { "data-testid": "new-posts", "data-count": notice.count } : { "data-testid": "feed-changed" })}
            className={cn(focusRing, "pointer-events-auto flex h-11 shrink-0 cursor-pointer items-center gap-2 rounded-full bg-primary px-5 font-medium text-primary-foreground shadow-lg shadow-black/25", state.loading && "cursor-progress")}>
            {state.loading ? <LoaderCircle className="size-4 motion-safe:animate-spin" aria-hidden /> : <ArrowUp className="size-4" aria-hidden />} {notice.kind === "new" ? (notice.more ? `${notice.count}+ new posts` : several(notice.count, "new post")) : "Your feed has changed"}
          </button>
        )}
        {!empty && notAnswering}
      </div>
      {empty && notAnswering && <div className="p-4 min-[720px]:px-0 min-[720px]:pt-0">{notAnswering}</div>}
      {partial && <div className="p-4 min-[720px]:px-0 min-[720px]:pt-0"><Notice tone="warn" testId="feed-partial" action={tail === "missing" && empty ? again : undefined}>{MISSING} We keep asking for them.</Notice></div>}
      {!state.opened && state.loading && <Quiet className="late px-4">Getting your feed.</Quiet>}
      <div ref={top} tabIndex={-1} data-testid="feed" data-source={state.source ?? undefined} data-revision={state.opened ? state.revision : undefined} className="space-y-10 outline-none min-[720px]:space-y-16">
        {posts.map((post, i) => (
          <div key={post.id} className="space-y-10">
            <PostView post={post} first={i === 0} />
            {i === gap && !partial && <div className="px-4 min-[720px]:px-0"><Notice tone="warn" testId="feed-partial" action={again}>{MISSING}</Notice></div>}
          </div>
        ))}
      </div>
      {state.opened && (
        <div className="px-4 min-[720px]:px-0">
          {tail === "more" && <Near near={() => void feed.more()} when={state.loading ? null : state.posts} />}
          {tail === "loading" && <Quiet className="late text-center">Getting older posts.</Quiet>}
          {tail === "failed" && <div className="pt-10"><Notice tone="warn" testId="older-failed" action={again}>Older posts aren't answering.</Notice></div>}
          {tail === "missing" && !empty && !(gap === posts.length - 1 && !partial) && <div className="pt-10"><Notice tone="warn" testId="feed-partial-end" action={again}>{MISSING} There may be older ones.</Notice></div>}
          {tail === "end" && !whole && !empty && gap !== posts.length - 1 && <div className="pt-10"><Notice tone="warn" testId="feed-partial-end" action={again}>That is the last post, but some above are missing right now.</Notice></div>}
          {tail === "end" && whole && !empty && <Quiet testId="feed-end" className="pt-14 text-center">You've seen it all.</Quiet>}
          {tail === "end" && whole && empty && <Empty />}
        </div>
      )}
    </div>
  );
}

function Empty() {
  return (
    <section data-testid="feed-empty" className="py-8">
      <h2 className="font-display text-3xl tracking-tight">Nothing here yet</h2>
      <p className="mt-2 max-w-[50ch] text-muted-foreground">Your feed shows what the people you follow post, newest first. Follow somebody, and their posts are here within seconds.</p>
      <div className="mt-6"><Listed /></div>
    </section>
  );
}
