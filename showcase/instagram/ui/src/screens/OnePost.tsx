import { Button, Column, Link, Notice, Quiet } from "../app/components";
import { useApp, useCopies, useFacts, useTitle } from "../app/context";
import { ifAway, useAsked } from "../app/live";
import type { Fact, Post } from "../app/types";
import { isCode } from "../logic/apiError";
import { PostView } from "./PostView";

export function OnePost({ id }: { id: string }) {
  const { session, nameOf } = useApp();
  const { data: post, error, reload } = useAsked<Post & { facts: Fact[] }>((again) => session.client.get(`/api/posts/${id}`, again), (_, e) => ifAway(e), id);
  useTitle(post ? `${nameOf(post.authorId)}'s ${post.kind}` : "Post");
  useFacts(post?.facts ?? []);
  useCopies(post ? id : null);
  if (isCode(error, "not-found", "invalid-request")) return <Column><Quiet testId="not-here">There is no post here. <Link to="/" className="underline underline-offset-4">Go to your feed</Link></Quiet></Column>;
  return (
    <div className="mx-auto w-full max-w-[680px] pb-16 min-[720px]:pt-8">
      {Boolean(error) && <div className="p-4 min-[720px]:px-0"><Notice tone="warn" testId="not-answering" action={<Button className="min-h-10" onClick={() => void reload()}>Try again</Button>}>This post isn't answering. We keep asking.</Notice></div>}
      {post ? <PostView post={post} first alone /> : !error && <Quiet className="late px-4">Getting the post.</Quiet>}
    </div>
  );
}
