import { useState } from "react";
import { cn } from "@/lib/utils";
import { focusRing, Link, textLink } from "../app/components";
import { useApp } from "../app/context";
import type { Post } from "../app/types";
import { ago, exactly } from "../logic/format";
import { Clip, Framed, Photo } from "../player/Media";

/** One post, as it hangs in a gallery: the picture first, and a label under it. */
export function PostView({ post, first = false, alone = false }: { post: Post; first?: boolean; /** On its own page. */ alone?: boolean }) {
  const { nameOf } = useApp();
  const by = nameOf(post.authorId);
  const Name = alone ? "h1" : "h2";
  return (
    <article data-testid={`post-${post.id}`} data-author={post.authorId} data-kind={post.kind} aria-label={`${by}, ${ago(post.createdAt)}`}>
      <Framed post={post}>{post.video ? <Clip post={post} by={by} first={first} /> : <Photo post={post} alt={`Photo by ${by}`} first={first} />}</Framed>
      <div className="px-4 pt-3 min-[720px]:px-0">
        <div className="flex items-baseline justify-between gap-4">
          <Name className="min-w-0 truncate font-display text-xl"><Link to={`/people/${post.authorId}`} className="hover:underline hover:underline-offset-4">{by}</Link></Name>
          <Link to={`/posts/${post.id}`} className="shrink-0 py-1 text-sm text-muted-foreground hover:text-foreground"><time dateTime={post.createdAt} title={exactly(post.createdAt)}>{ago(post.createdAt)}</time></Link>
        </div>
        {post.caption && <Caption text={post.caption} whole={alone} />}
      </div>
    </article>
  );
}

const LONG = 220;

function Caption({ text, whole }: { text: string; whole: boolean }) {
  const long = !whole && (text.length > LONG || text.split("\n").length > 4);
  const [open, setOpen] = useState(false);
  return (
    <>
      <p data-testid="caption" dir="auto" className={cn("mt-1 max-w-[65ch] leading-relaxed whitespace-pre-line [overflow-wrap:anywhere]", long && !open && "line-clamp-3")}>{text}</p>
      {long && !open && <button type="button" onClick={() => setOpen(true)} className={cn(textLink, focusRing, "min-h-8 cursor-pointer text-sm text-muted-foreground")}>Read all of it</button>}
    </>
  );
}
