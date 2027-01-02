import { useLayoutEffect, useState, useSyncExternalStore } from "react";
import { Play } from "lucide-react";
import { cn } from "@/lib/utils";
import { Button, Column, focusRing, Heading, Link, Near, Notice, Quiet } from "../app/components";
import { useApp, useFacts, useTitle } from "../app/context";
import { ifAway, useRepeat } from "../app/live";
import { cameBack, placeOn } from "../app/route";
import type { Post } from "../app/types";
import { isCode } from "../logic/apiError";
import { ago, whole } from "../logic/format";
import { IN_THE_GRID } from "../logic/picture";
import { Photo } from "../player/Media";
import { FollowButton, NOT_NOW, useAskedPerson } from "./People";

export function Profile({ id }: { id: string }) {
  const { session, nameOf } = useApp();
  const name = nameOf(id);
  useTitle(name);
  const { person, error } = useAskedPerson(id);
  const posts = usePosts(id);
  const mine = id === session.client.person;
  if (isCode(error, "not-found")) return <Column><Quiet testId="nobody">Nobody here has this name. <Link to="/people" className="underline underline-offset-4">See who is here</Link></Quiet></Column>;
  const count = (testId: string, label: string, n: number | null | undefined, away: boolean, said = n == null ? "" : whole(n)) => (
    <div className="min-w-0">
      <dd data-testid={testId} className={cn("tabular-nums", away ? "text-sm text-muted-foreground" : "text-xl")}>{away ? NOT_NOW : said || "–"}</dd>
      <dt className="text-sm text-muted-foreground">{label}</dt>
    </div>
  );
  const away = Boolean(error) && !person;
  return (
    <Column className="space-y-8">
      <header className="space-y-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <Heading>{name}</Heading>
          {mine ? <Link to="/new" className="inline-flex min-h-11 items-center rounded-md bg-primary px-5 font-medium text-primary-foreground hover:bg-primary/88">New post</Link> : person && <FollowButton person={person} />}
        </div>
        <dl className="flex gap-8 [&>div]:flex [&>div]:flex-col">
          {count("posts-count", "posts", posts.total, Boolean(posts.error) && posts.total === null, posts.total === null ? "" : posts.total >= 1000 ? "1000+" : whole(posts.total))}
          {count("followers", "followers", person?.followers, away)}
          {count("following", "following", person?.following, away)}
        </dl>
      </header>
      {Boolean(posts.error) && <Notice tone="warn" testId="not-answering" action={<Button className="min-h-10" busy={posts.loading} onClick={posts.again}>Try again</Button>}>{posts.items.length ? "Older posts aren't" : `${mine ? "Your" : `${name}'s`} posts aren't`} answering.</Notice>}
      {posts.total === 0 && posts.items.length === 0 && <Quiet testId="no-posts">{mine ? "You haven't posted anything yet." : `${name} hasn't posted anything yet.`}</Quiet>}
      <ul data-testid="grid" className="-mx-4 grid grid-cols-3 gap-0.5 min-[720px]:mx-0 min-[720px]:gap-1">
        {posts.items.map((p, i) => <Tile key={p.id} post={p} name={name} first={i < 6} />)}
      </ul>
      {posts.more && <Near near={posts.next} when={posts.items} />}
      {posts.loading && <Quiet className="late text-center">Getting the posts.</Quiet>}
    </Column>
  );
}

const Tile = ({ post, name, first }: { post: Post; name: string; first: boolean }) => (
  <li data-testid={`post-${post.id}`} data-author={post.authorId}>
    <Link to={`/posts/${post.id}`} aria-label={`${post.kind === "video" ? "Video" : "Photo"}, ${ago(post.createdAt)}${post.caption ? `: ${post.caption.slice(0, 100)}` : ""}`} className={cn(focusRing, "relative block aspect-square overflow-hidden bg-muted focus-visible:z-10")}>
      <Photo post={post} alt={`By ${name}`} sizes={IN_THE_GRID} first={first} fill />
      {post.kind === "video" && <span className="absolute top-2 right-2 grid size-7 place-items-center rounded-full bg-black/60 text-white"><Play className="ml-0.5 size-3.5 fill-current" aria-hidden /></span>}
    </Link>
  </li>
);

/** A person's posts. The first page is asked for again until it can be had; later ones on a press. */
function usePosts(id: string) {
  const { session } = useApp();
  const [posts] = useState(() => session.postsOf(id, cameBack()));
  const state = useSyncExternalStore(posts.subscribe, posts.snapshot);
  const look = useRepeat((again) => posts.look(again), () => (posts.state.opened ? null : ifAway(posts.state.error)), id);
  useLayoutEffect(() => void (cameBack() && window.scrollTo(0, placeOn(window.location.pathname))), []);
  useFacts(state.facts);
  return {
    ...state, loading: state.loading || (!state.opened && !state.error), more: state.cursor !== null && !state.error,
    next: () => void posts.more(), again: () => void (state.opened && state.cursor ? posts.more(true) : look()),
  };
}
