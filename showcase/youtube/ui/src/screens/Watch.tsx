import { useApp, useFacts, useTitle } from "../app/context";
import { Failure, Link, Quiet, textLink, Words } from "../app/components";
import { useLive } from "../app/live";
import type { Clip } from "../app/types";
import { ApiError } from "../logic/apiError";
import { dayAndTime } from "../logic/format";
import { onItsWay, statusWord } from "../logic/saying";
import { Player } from "../player/Player";

export function Watch({ id }: { id: string }) {
  const { person } = useApp();
  const { data: clip, error } = useLive<Clip>(`/api/clips/${id}`, (c, e) => (c ? (onItsWay(c.status) ? 1000 : null) : e instanceof ApiError && e.maybeLater ? 5000 : null));
  useTitle(clip?.title ?? "Clip");
  useFacts(clip?.facts ?? [], clip?.processing?.workflowId ?? null);

  if (error instanceof ApiError && error.status === 404) return <Quiet testId="not-found">There is no such clip, or it isn't ready yet. <Link to="/" className={textLink}>Back to the shelf</Link></Quiet>;
  if (!clip) return error ? <Failure error={error} /> : <Quiet>Getting the clip…</Quiet>;
  if (clip.status !== "ready")
    return <Quiet testId="not-ready"><Words className="font-medium text-foreground">{clip.title}</Words>: {statusWord(clip).text.toLowerCase()}. Only you can see it until it is ready. <Link to={`/bench/${id}`} className={textLink}>Follow it on your bench</Link></Quiet>;

  return (
    <article>
      <Player clipId={id} title={clip.title} poster={clip.stillUrl}>
        <header className="space-y-1">
          <h1 className="text-2xl leading-tight font-semibold tracking-tight"><Words>{clip.title}</Words></h1>
          {clip.summary && <p><Words>{clip.summary}</Words></p>}
          <p className="text-sm text-muted-foreground">From {clip.bench.name}{clip.readyAt && `, ${dayAndTime(clip.readyAt)}`}{person?.bench?.id === clip.bench.id && <>. <Link to={`/bench/${id}`} className={textLink}>How it was processed</Link></>}</p>
        </header>
      </Player>
    </article>
  );
}
