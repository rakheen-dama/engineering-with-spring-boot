import { DeliveryBadge } from "@/app/badges";
import { Cell, Empty, ErrorBanner, JsonView, KeyValue, ListState, Mono, Pager, Refresh, Section, Select, Table } from "@/app/components";
import { useData, useFacts, usePage } from "@/app/context";
import { dateTime, time } from "@/app/format";
import { go, link, type Route } from "@/app/hash";
import type { Delivery, DeliveryDetails, WebhookEndpoint } from "@/app/types";
import { cn } from "@/lib/utils";

// The delivery log: every webhook sent or waiting, each with its attempts and the next try.

/** Read again when the next try is due; nothing is in progress when none is waiting. */
const due = (items: Delivery[]) => {
  const waits = items.flatMap((d) => (d.status === "pending" ? [d.nextAttemptAt ? Date.parse(d.nextAttemptAt) - Date.now() : 0] : []));
  return waits.length ? Math.min(60_000, Math.max(2000, Math.min(...waits) + 500)) : null;
};

export function DeliveryLog({ route, endpoints }: { route: Route; endpoints: WebhookEndpoint[] }) {
  const status = route.params.get("status") ?? "";
  const endpointId = route.params.get("endpoint") ?? "";
  const selected = route.params.get("delivery");
  const list = usePage<Delivery>("/api/webhook-deliveries", { status, endpointId }, (page) => due(page.items));
  const show = (change: Record<string, string | null>) => go("developers", { status, endpoint: endpointId, delivery: selected, ...change });
  // An endpoint that was deleted is still in the log, so it stays a choice while it is chosen.
  const known = endpoints.some((e) => e.id === endpointId) || !endpointId ? [] : [[endpointId, endpointId] as [string, string]];

  return (
    <div className="grid items-start gap-4 lg:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
      <Section
        title="Delivery log"
        testId="deliveries"
        actions={
          <>
            <Select label="Status" testId="deliveries-status" value={status} onChange={(v) => show({ status: v })} options={[["", "all"], ["pending", "pending"], ["delivered", "delivered"], ["failed", "failed"]]} />
            <Select label="Endpoint" testId="deliveries-endpoint" value={endpointId} onChange={(v) => show({ endpoint: v })} options={[["", "all"], ...endpoints.map((e): [string, string] => [e.id, e.url]), ...known]} />
            <Refresh list={list} testId="deliveries-refresh" />
          </>
        }
      >
        <ErrorBanner error={list.error} testId="deliveries-error" />
        <ListState list={list} empty="No deliveries." />
        {!!list.data?.items.length && (
          <Table head={["Event", "Payment", "Status", "Attempts", "Next try", "Created"]}>
            {list.data.items.map((d) => (
              <tr key={d.id} data-testid="delivery-row" data-delivery-id={d.id} data-payment-id={d.paymentIntent} data-type={d.type} data-status={d.status} className={cn(selected === d.id && "bg-muted")}>
                <Cell><a className="font-mono text-xs text-primary hover:underline" aria-current={selected === d.id ? "true" : undefined} href={link("developers", { status, endpoint: endpointId, delivery: d.id })}>{d.type.replace("payment_intent.", "")}</a></Cell>
                <Cell><a className="font-mono text-xs hover:underline" href={link("payments", { id: d.paymentIntent })} title={d.paymentIntent}>{d.paymentIntent.slice(0, 11)}…</a></Cell>
                <Cell><DeliveryBadge delivery={d} /></Cell>
                <Cell testId="delivery-attempts" className="whitespace-nowrap tabular-nums">{d.attempts} of {d.maxAttempts}</Cell>
                <Cell testId="delivery-next" className="tabular-nums">{d.status === "pending" ? time(d.nextAttemptAt) : "–"}</Cell>
                <Cell className="whitespace-nowrap tabular-nums">{dateTime(d.createdAt)}</Cell>
              </tr>
            ))}
          </Table>
        )}
        <Pager list={list} testId="deliveries" />
      </Section>
      {selected ? <DeliveryCard key={selected} id={selected} /> : <Section title="Delivery"><Empty>Choose a delivery to see what was sent and every attempt.</Empty></Section>}
    </div>
  );
}

function DeliveryCard({ id }: { id: string }) {
  const delivery = useData<DeliveryDetails>(`/api/webhook-deliveries/${encodeURIComponent(id)}`, (d) => due([d]));
  const d = delivery.data;
  useFacts(d?.facts ?? []);
  return (
    <Section title="Delivery" testId="delivery-details" actions={<>{d && <DeliveryBadge delivery={d} />}<Refresh list={delivery} testId="delivery-refresh" /></>}>
      <ErrorBanner error={delivery.error} testId="delivery-error" />
      {!d && !delivery.error && <Empty>Loading…</Empty>}
      {d && (
        <div className="space-y-4">
          <KeyValue
            rows={[
              ["Event", <Mono key="t">{d.type}</Mono>],
              ["Event id", <Mono key="e" testId="delivery-event-id">{d.eventId}</Mono>],
              ["Payment", <a key="p" className="font-mono text-xs break-all text-primary hover:underline" href={link("payments", { id: d.paymentIntent })}>{d.paymentIntent}</a>],
              ["To", <Mono key="u">{d.url}</Mono>],
              ["Next try", d.status === "pending" ? time(d.nextAttemptAt) : "none: it is over"],
            ]}
          />
          {d.attemptLog.length === 0 ? <Empty>No attempt yet.</Empty> : (
            <Table head={["", "At", "Took", "Answer"]} testId="attempt-log">
              {d.attemptLog.map((a) => (
                <tr key={a.number} data-testid="delivery-attempt">
                  <Cell className="tabular-nums">{a.number}</Cell>
                  <Cell className="tabular-nums">{time(a.at)}</Cell>
                  <Cell className="whitespace-nowrap tabular-nums">{a.durationMs} ms</Cell>
                  <Cell>{[a.statusCode, a.error].filter((x) => x !== null).join(" ") || "–"}</Cell>
                </tr>
              ))}
            </Table>
          )}
          <JsonView text={d.payload} label="Body as sent" testId="delivery-payload" />
        </div>
      )}
    </Section>
  );
}
