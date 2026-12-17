import { useEffect, useRef, useState, type ReactNode } from "react";
import { X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { get } from "@/app/api";
import { useApp, useFacts, useNow, usePolling } from "@/app/context";
import { Empty, ErrorBanner, JsonView, KeyValue, Mono, Section, StatusBadge } from "@/app/components";
import { DeliveryStatusBadge } from "@/app/badges";
import { secondsUntil, short, time } from "@/app/format";
import { go, type Route } from "@/app/hash";
import type { DeliveryDetail, DeliveryPage, DeliveryStatus, DeliverySummary, Endpoint, TimelineEntry } from "@/app/types";

// The delivery log (delivery-service): newest first, refreshed every second while anything is on its way.
// The detail shows the event as sent and every attempt, with gaps made explicit (an attempt whose worker died).

const STATUSES: DeliveryStatus[] = ["PENDING", "IN_FLIGHT", "DELIVERED", "DEAD", "CANCELLED"];

export function DeliveriesScreen({ route }: { route: Route }) {
  const { account } = useApp();
  const endpointId = route.params.get("endpointId") ?? "";
  const status = route.params.get("status") ?? "";
  const subject = route.params.get("subject") ?? "";
  const [page, setPage] = useState<DeliveryPage | null>(null);
  const [older, setOlder] = useState<DeliverySummary[]>([]);
  const [olderCursor, setOlderCursor] = useState<number | null>(null);
  const [endpoints, setEndpoints] = useState<Endpoint[]>([]);
  const [error, setError] = useState<unknown>(null);
  const [selected, setSelected] = useState<number | null>(null);
  const seen = useRef(new Set<number>());

  const query = new URLSearchParams();
  if (endpointId) query.set("endpointId", endpointId);
  if (status) query.set("status", status);
  if (subject) query.set("subject", subject);
  const busy = page?.items.some((d) => d.status === "PENDING" || d.status === "IN_FLIGHT") ?? false;

  usePolling(
    async () => {
      try {
        const p = await get<DeliveryPage>(`/api/accounts/${account}/deliveries?${query}`, { background: true });
        setPage(p);
        setError(null);
        if (olderCursor === null) setOlderCursor(p.nextBefore);
      } catch (e) {
        setError(e);
      }
    },
    busy ? 1000 : 2000,
    [account, endpointId, status, subject, busy],
  );

  useEffect(() => {
    setOlder([]);
    setOlderCursor(null);
    get<Endpoint[]>(`/api/accounts/${account}/endpoints`, { background: true }).then(setEndpoints).catch(() => setEndpoints([]));
  }, [account, endpointId, status, subject]);

  const url = (id: string) => endpoints.find((e) => e.id === id)?.url ?? short(id);
  const rows = [...(page?.items ?? []), ...older.filter((o) => !page?.items.some((p) => p.id === o.id))];
  const max = page?.maxAttempts ?? 8;
  const setFilter = (key: string, value: string) => {
    const params: Record<string, string> = { endpointId, status, subject };
    params[key] = value;
    go("deliveries", Object.fromEntries(Object.entries(params).filter(([, v]) => v)));
  };

  return (
    <div className="grid gap-4 xl:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
      <Section
        title="Deliveries"
        testId="deliveries"
        actions={
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <select aria-label="filter by endpoint" data-testid="filter-endpoint" className="h-8 rounded-md border bg-background px-2 text-xs" value={endpointId} onChange={(e) => setFilter("endpointId", e.target.value)}>
              <option value="">all endpoints</option>
              {endpoints.map((e) => (
                <option key={e.id} value={e.id}>{e.url}</option>
              ))}
            </select>
            <select aria-label="filter by status" data-testid="filter-status" className="h-8 rounded-md border bg-background px-2 text-xs" value={status} onChange={(e) => setFilter("status", e.target.value)}>
              <option value="">any status</option>
              {STATUSES.map((s) => (
                <option key={s} value={s}>{s.toLowerCase().replace("_", " ")}</option>
              ))}
            </select>
            {subject && (
              <button type="button" data-testid="clear-subject" className="inline-flex items-center gap-1 rounded-md border px-2 py-1 text-xs" onClick={() => setFilter("subject", "")}>
                order {short(subject)} <X className="size-3" />
              </button>
            )}
          </div>
        }
      >
        <ErrorBanner error={error} />
        {page && rows.length === 0 && <Empty>No deliveries yet. Create an order on the Store screen.</Empty>}
        <div className="overflow-x-auto">
          <table className="w-full text-sm">
            <thead className="text-left text-xs text-muted-foreground">
              <tr>
                <th className="py-1.5 pr-3 font-normal">event</th>
                <th className="py-1.5 pr-3 font-normal">webhook-id</th>
                <th className="py-1.5 pr-3 font-normal">endpoint</th>
                <th className="py-1.5 pr-3 font-normal">status</th>
                <th className="py-1.5 pr-3 font-normal">attempts</th>
                <th className="py-1.5 font-normal">next / done</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((d) => {
                const fresh = !seen.current.has(d.id);
                seen.current.add(d.id);
                return (
                  <tr
                    key={d.id}
                    data-testid="delivery-row"
                    data-delivery-id={d.id}
                    data-event-type={d.eventType}
                    data-status={d.status}
                    data-attempts={d.attempts}
                    tabIndex={0}
                    onClick={() => setSelected(d.id)}
                    onKeyDown={(e) => e.key === "Enter" && setSelected(d.id)}
                    className={`cursor-pointer border-t hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring ${selected === d.id ? "bg-muted" : ""} ${fresh && page ? "flash" : ""}`}
                  >
                    <td className="py-2 pr-3"><Mono>{d.eventType}</Mono></td>
                    <td className="py-2 pr-3"><Mono testId="delivery-webhook-id" title={d.eventId}>{short(d.eventId, 14)}</Mono></td>
                    <td className="max-w-48 truncate py-2 pr-3" title={url(d.endpointId)}><Mono>{url(d.endpointId)}</Mono></td>
                    <td className="py-2 pr-3"><DeliveryStatusBadge status={d.status} /></td>
                    <td className="py-2 pr-3 whitespace-nowrap" data-testid="delivery-attempts">{d.attempts} of {max}</td>
                    <td className="py-2 text-xs whitespace-nowrap text-muted-foreground">
                      {d.status === "PENDING" ? `next ${time(d.nextAttemptAt)}` : d.finishedAt ? time(d.finishedAt) : "–"}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
        {olderCursor && (
          <div className="mt-3 text-center">
            <Button
              variant="outline"
              size="sm"
              data-testid="load-older"
              onClick={async () => {
                const q = new URLSearchParams(query);
                q.set("before", String(olderCursor));
                const p = await get<DeliveryPage>(`/api/accounts/${account}/deliveries?${q}`);
                setOlder((o) => [...o, ...p.items]);
                setOlderCursor(p.nextBefore);
              }}
            >
              Load older
            </Button>
          </div>
        )}
      </Section>
      <DeliveryDetailView id={selected} endpointUrl={url} />
    </div>
  );
}

function DeliveryDetailView({ id, endpointUrl }: { id: number | null; endpointUrl: (id: string) => string }) {
  const { account } = useApp();
  const now = useNow();
  const [detail, setDetail] = useState<DeliveryDetail | null>(null);
  const [error, setError] = useState<unknown>(null);

  usePolling(
    async () => {
      if (id === null) return;
      try {
        setDetail(await get<DeliveryDetail>(`/api/accounts/${account}/deliveries/${id}`, { background: true }));
        setError(null);
      } catch (e) {
        setError(e);
      }
    },
    1000,
    [id, account],
  );

  const d = detail && detail.delivery.id === id ? detail : null;
  const lagMs = d?.occurredAt ? new Date(d.receivedAt).getTime() - new Date(d.occurredAt).getTime() : null;
  const next = d ? secondsUntil(d.delivery.nextAttemptAt, now) : null;
  const missing = d?.timeline.filter((t) => t.kind === "NO_RESULT") ?? [];

  useFacts(
    d
      ? [
          ...(lagMs !== null ? [{ key: "lag", text: `event received by delivery-service ${Math.max(0, lagMs)} ms after the order changed` }] : []),
          { key: "fanout", text: `fanned out to ${d.fanOut} endpoint${d.fanOut === 1 ? "" : "s"}` },
          ...(d.delivery.status === "PENDING" && d.delivery.attempts > 0 && next !== null
            ? [
                {
                  key: "retry",
                  text: `attempt ${d.delivery.attempts + 1} of ${d.maxAttempts}; next in ≈ ${Math.max(0, next).toFixed(1)} s (full jitter, ceiling ${((d.retryCeilingMs ?? 0) / 1000).toFixed(0)} s)`,
                },
              ]
            : []),
          ...(d.delivery.status === "DELIVERED" ? [{ key: "done", text: `delivered after ${d.delivery.attempts} attempt${d.delivery.attempts === 1 ? "" : "s"}` }] : []),
          { key: "claim", text: `claim #${d.claim}: only the current claim may record an outcome` },
          ...missing.map((m) => ({ key: `gap-${m.run}-${m.attempt}`, text: `attempt ${m.attempt} left no result: its worker stopped, and the lease brought the delivery back` })),
        ]
      : [],
  );

  return (
    <Section title={id === null ? "Delivery" : `Delivery #${id}`} testId="delivery-detail">
      <ErrorBanner error={error} />
      {!d ? (
        <Empty>{id === null ? "Select a delivery to see its attempts." : "Loading…"}</Empty>
      ) : (
        <div className="space-y-4">
          <KeyValue
            rows={[
              ["Status", <DeliveryStatusBadge key="s" status={d.delivery.status} />],
              ["Event", <Mono key="e">{d.delivery.eventType}</Mono>],
              ["webhook-id", <Mono key="w" testId="detail-webhook-id">{d.delivery.eventId}</Mono>],
              ["Endpoint", <Mono key="u">{endpointUrl(d.delivery.endpointId)}</Mono>],
              ["Attempts", <span key="a" data-testid="detail-attempts">{d.delivery.attempts} of {d.maxAttempts}</span>],
              ...(d.delivery.status === "PENDING"
                ? ([["Next attempt", <span key="n">{time(d.delivery.nextAttemptAt)}{next !== null && next > 0 ? ` (in ${next.toFixed(0)} s)` : ""}</span>]] as [string, ReactNode][])
                : []),
            ]}
          />
          <div>
            <h3 className="mb-2 text-xs font-semibold uppercase tracking-wide text-muted-foreground">Attempts</h3>
            <Timeline entries={d.timeline} />
          </div>
          <JsonView text={d.payload} testId="delivery-payload" />
        </div>
      )}
    </Section>
  );
}

function Timeline({ entries }: { entries: TimelineEntry[] }) {
  if (entries.length === 0) return <p className="text-sm text-muted-foreground">No attempt yet.</p>;
  let lastRun = 1;
  return (
    <ol className="space-y-2" data-testid="timeline">
      {entries.map((t) => {
        const replayed = t.run !== lastRun;
        lastRun = t.run;
        const r = t.result;
        return (
          <li key={`${t.run}-${t.attempt}-${r?.startedAt ?? ""}`}>
            {replayed && <p data-testid="timeline-replay" className="my-2 border-t pt-2 text-xs text-muted-foreground">replayed: the retry budget started again</p>}
            <div
              data-testid="timeline-entry"
              data-attempt={t.attempt}
              data-kind={t.kind}
              data-run={t.run}
              data-status-code={r?.statusCode ?? ""}
              className="rounded-md border px-3 py-2 text-sm"
            >
              <div className="flex flex-wrap items-center gap-2">
                <span className="font-medium">attempt {t.attempt}</span>
                {t.kind === "NO_RESULT" && <StatusBadge tone="warn">no result recorded</StatusBadge>}
                {t.kind === "IN_FLIGHT" && <StatusBadge tone="info">in flight</StatusBadge>}
                {r && (r.statusCode !== null ? (
                  <StatusBadge tone={r.statusCode < 300 ? "ok" : "error"}>HTTP {r.statusCode}</StatusBadge>
                ) : (
                  <StatusBadge tone="error">{r.error}</StatusBadge>
                ))}
                {r && <span className="text-xs text-muted-foreground">{time(r.startedAt)} · {r.durationMs} ms</span>}
                {r?.nextAttemptAt && <span className="text-xs text-muted-foreground">retry due {time(r.nextAttemptAt)}</span>}
              </div>
              {t.kind === "NO_RESULT" && <p className="mt-1 text-xs text-muted-foreground">{t.note}</p>}
              {r?.responseBody && <pre className="mt-1.5 max-h-24 overflow-auto rounded bg-muted px-2 py-1 font-mono text-xs">{r.responseBody}</pre>}
            </div>
          </li>
        );
      })}
    </ol>
  );
}
