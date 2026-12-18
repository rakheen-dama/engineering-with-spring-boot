import { useState } from "react";
import { Globe, Hourglass, Search, Unplug, WifiOff, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { del, post, put, url } from "@/app/api";
import { NetworkBadge } from "@/app/badges";
import { Cell, Empty, ErrorBanner, JsonView, Mono, Refresh, Section, StatusBadge, Table } from "@/app/components";
import { useAction, useApp, useData, useRestart, type Loaded } from "@/app/context";
import { dateTime, money, parseAmount, plainAmount, plural, time } from "@/app/format";
import { go, type Route } from "@/app/hash";
import type { FaultKind, Faults, NetworkRecord, NetworkRecords, ShopRequest, ShopWebhook, WebhookMode } from "@/app/types";

// The stand-ins for the world around Copperbell: make the card network or the shop misbehave, and see what each of them
// recorded, next to what our own screens say. Demo only.

export function OutsideWorldScreen({ route }: { route: Route }) {
  const payment = route.params.get("payment");
  // A fault that waits or an answer being held is something in progress: whatever it does shows up here.
  const [busy, setBusy] = useState(false);
  const faults = useData<Faults>("/api/demo/network/faults", (f) => {
    const now = f.waiting.length > 0 || f.holding > 0;
    if (now !== busy) setBusy(now);
    return now ? 2000 : null;
  });
  return (
    <div className="space-y-4">
      <h1 className="sr-only">Outside world</h1>
      <p data-testid="outside-banner" className="flex items-center gap-2 rounded-md border border-dashed border-warn bg-warn/10 px-3 py-2 text-sm">
        <Globe className="size-4 shrink-0" aria-hidden />
        <span><strong>This is not Copperbell.</strong> A stand-in card network and a demo shop play the world around it. In production neither exists, and nor does this screen.</span>
      </p>
      <div className="grid items-start gap-4 lg:grid-cols-2">
        <FaultControls faults={faults} />
        <ShopControls />
      </div>
      <PaymentFilter key={payment} payment={payment} />
      <NetworkSays payment={payment} busy={busy} />
      <ShopWebhooks payment={payment} busy={busy} />
      <ShopRequests busy={busy} />
    </div>
  );
}

const FAULT_WORDS: Record<FaultKind, string> = { lose_answer: "lose the answer", lose_request: "lose the request", slow_answer: "answer slowly" };

function FaultControls({ faults }: { faults: Loaded<Faults> }) {
  const { toast } = useApp();
  const [delay, setDelay] = useState("3000");
  const action = useAction();
  const add = (kind: FaultKind, text: string, more = {}) =>
    action.run(async () => {
      await post<Faults>("/api/demo/network/faults", { kind, ...more });
      toast(text, "ok");
      faults.reload();
    });
  return (
    <Section title="The card network misbehaves" testId="network-faults" actions={<Refresh list={faults} testId="faults-refresh" />}>
      <div className="space-y-4">
        <ErrorBanner error={faults.error} />
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" data-testid="lose-answer" disabled={action.busy} onClick={() => add("lose_answer", "The next answer will be lost")}><Unplug /> Lose the next answer</Button>
          <Button variant="outline" data-testid="lose-request" disabled={action.busy} onClick={() => add("lose_request", "The next request will be lost")}><WifiOff /> Lose the next request</Button>
        </div>
        <form
          className="flex flex-wrap items-center gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            add("slow_answer", `The next answer will take ${delay} ms`, { delayMs: Number(delay) });
          }}
        >
          <Button type="submit" variant="outline" data-testid="slow-answer" disabled={action.busy}><Hourglass /> Answer slowly</Button>
          <Label htmlFor="slow-delay" className="text-xs font-normal text-muted-foreground">after</Label>
          <Input id="slow-delay" data-testid="slow-delay" type="number" min={1} max={7000} step={1} required className="w-24" value={delay} onChange={(e) => setDelay(e.target.value)} />
          <span className="text-xs text-muted-foreground">ms (up to 7,000: we give up after 8 s)</span>
        </form>
        <ErrorBanner error={action.error} testId="fault-error" />
        <p className="text-sm text-muted-foreground">
          A lost answer: the network charges the card, and we never hear it. A lost request: the network never hears us. Each is used up by one charge.
        </p>
        {faults.data && (
          <div className="flex flex-wrap items-center gap-2 text-sm" data-testid="faults-waiting" data-count={faults.data.waiting.length}>
            <span>Next charges:</span>
            {faults.data.waiting.length === 0 && <StatusBadge tone="ok">answered normally</StatusBadge>}
            {faults.data.waiting.map((f, i) => <StatusBadge key={i} tone="warn" testId="fault-waiting">{FAULT_WORDS[f.kind]}{f.delayMs ? ` (${f.delayMs} ms)` : ""}</StatusBadge>)}
            {faults.data.holding > 0 && <StatusBadge tone="info" testId="faults-holding">{plural(faults.data.holding, "answer")} being held</StatusBadge>}
            {faults.data.waiting.length > 0 && (
              <Button
                size="xs"
                variant="ghost"
                data-testid="clear-faults"
                disabled={action.busy}
                onClick={() =>
                  action.run(async () => {
                    await del<Faults>("/api/demo/network/faults");
                    faults.reload();
                  })
                }
              >
                <X /> Forget them
              </Button>
            )}
          </div>
        )}
      </div>
    </Section>
  );
}

function ShopControls() {
  const mode = useData<WebhookMode>("/api/demo/shop/webhook-mode");
  const [chosen, setChosen] = useState<WebhookMode["mode"] | null>(null); // until the shop has confirmed it
  const action = useAction();
  const shown = chosen ?? mode.data?.mode;
  const set = (next: WebhookMode["mode"]) =>
    action.run(async () => {
      setChosen(next);
      try {
        await put<WebhookMode>("/api/demo/shop/webhook-mode", { mode: next });
        await mode.reload();
      } finally {
        setChosen(null);
      }
    });
  return (
    <Section title="The demo shop's webhook receiver" testId="shop-webhook-mode" actions={<Refresh list={mode} testId="mode-refresh" />}>
      <div className="space-y-4">
        <ErrorBanner error={mode.error} testId="mode-error" />
        <fieldset className="flex flex-wrap gap-4 text-sm" disabled={!mode.data || action.busy}>
          <legend className="mb-2 text-muted-foreground">How it answers us</legend>
          <label className="flex items-center gap-1.5"><input type="radio" name="mode" data-testid="shop-normal" checked={shown === "normal"} onChange={() => set("normal")} /> normally</label>
          <label className="flex items-center gap-1.5"><input type="radio" name="mode" data-testid="shop-unavailable" checked={shown === "unavailable"} onChange={() => set("unavailable")} /> with 503, as if it were down</label>
        </fieldset>
        <ErrorBanner error={action.error} testId="set-mode-error" />
        {mode.data && (
          <p className="text-sm text-muted-foreground">
            {mode.data.endpointId ? <>Registered with Copperbell as <Mono>{mode.data.endpointId}</Mono>.</> : "Not registered with Copperbell yet."}
          </p>
        )}
      </div>
    </Section>
  );
}

/** Both lists below, for one payment. */
function PaymentFilter({ payment }: { payment: string | null }) {
  const [typed, setTyped] = useState(payment ?? "");
  return (
    <form
      className="flex flex-wrap items-center gap-2 rounded-lg border bg-card px-4 py-3"
      onSubmit={(e) => {
        e.preventDefault();
        go("outside", { payment: typed.trim() });
      }}
    >
      <Label htmlFor="outside-payment">One payment only</Label>
      <Input id="outside-payment" data-testid="outside-payment" className="w-80 font-mono text-xs md:text-xs" placeholder="pi_…" value={typed} onChange={(e) => setTyped(e.target.value)} />
      <Button type="submit" size="sm" variant="outline" data-testid="outside-search"><Search /> Show</Button>
      {payment && <Button type="button" size="sm" variant="ghost" data-testid="outside-all" onClick={() => go("outside")}><X /> Show all</Button>}
    </form>
  );
}

function NetworkSays({ payment, busy }: { payment: string | null; busy: boolean }) {
  const records = useData<NetworkRecords>(url("/api/demo/network/authorizations", { order: payment }), () => (busy ? 2000 : null));
  useRestart(records, busy);
  const items = records.data?.items;
  return (
    <Section
      title="What the card network recorded"
      testId="network-records"
      actions={
        <>
          {payment && records.data && <span data-testid="network-approvals" data-count={records.data.approvals} className="text-sm">{plural(records.data.approvals, "approval")}</span>}
          <Refresh list={records} testId="network-refresh" />
        </>
      }
    >
      <ErrorBanner error={records.error} testId="network-error" />
      {!items && !records.error && <Empty>Loading…</Empty>}
      {items?.length === 0 && <Empty testId="network-empty">{payment ? "The network has never heard of this payment." : "Nothing yet."}</Empty>}
      {!!items?.length && (
        <Table head={["Payment", "Card", "Amount", "Status", "At", "In the settlement file"]}>
          {items.map((r) => <NetworkRow key={r.reference} record={r} changed={() => records.reload()} />)}
        </Table>
      )}
    </Section>
  );
}

function NetworkRow({ record: r, changed }: { record: NetworkRecord; changed: () => void }) {
  const currency = r.currency ?? "usd";
  const [typed, setTyped] = useState("");
  const action = useAction();
  const settle = (settlement: NetworkRecord["settlement"]) =>
    action.run(async () => {
      await put<NetworkRecord>(`/api/demo/network/authorizations/${encodeURIComponent(r.reference)}/settlement`, settlement);
      setTyped("");
      changed();
    });
  const amount = parseAmount(typed, currency);
  const { included, amount: other } = r.settlement;
  return (
    <tr data-testid="network-record" data-payment-id={r.order ?? ""} data-reference={r.reference} data-status={r.status} data-included={included}>
      <Cell><Mono className="block">{r.order ?? "never arrived"}</Mono><Mono className="text-muted-foreground">{r.reference}</Mono></Cell>
      <Cell className="font-mono text-xs whitespace-nowrap">{r.last4 ? `•••• ${r.last4}` : "–"}</Cell>
      <Cell className="tabular-nums">{r.amount === null ? "–" : money(r.amount, currency)}</Cell>
      <Cell><NetworkBadge record={r} /></Cell>
      <Cell className="whitespace-nowrap tabular-nums">{dateTime(r.at)}</Cell>
      <Cell className="min-w-72">
        {r.status !== "approved" || r.amount === null ? "–" : (
          <div className="space-y-2">
            <p data-testid="settlement-says" className="text-sm">{!included ? "left out" : other === null ? "yes, as approved" : `yes, as ${money(other, currency)}`}</p>
            <form
              className="flex flex-wrap items-center gap-2"
              onSubmit={(e) => {
                e.preventDefault();
                if (amount !== null) settle({ included: true, amount });
              }}
            >
              {included
                ? <Button type="button" size="sm" variant="outline" data-testid="leave-out" disabled={action.busy} onClick={() => settle({ included: false, amount: other })}>Leave out</Button>
                : <Button type="button" size="sm" variant="outline" data-testid="put-back" disabled={action.busy} onClick={() => settle({ included: true, amount: other })}>Put back</Button>}
              <Input aria-label={`settle ${r.order ?? r.reference} as`} data-testid="settle-amount" inputMode="decimal" className="h-7 w-24 text-xs md:text-xs" placeholder={plainAmount(r.amount, currency)} aria-invalid={typed !== "" && amount === null} value={typed} onChange={(e) => setTyped(e.target.value)} />
              <Button type="submit" size="sm" variant="outline" data-testid="settle-as" disabled={action.busy || amount === null}>Settle as</Button>
              {other !== null && <Button type="button" size="sm" variant="ghost" data-testid="settle-normally" disabled={action.busy} onClick={() => settle({ included, amount: null })}>As approved</Button>}
            </form>
            <ErrorBanner error={action.error} testId="settle-error" />
          </div>
        )}
      </Cell>
    </tr>
  );
}

function ShopWebhooks({ payment, busy }: { payment: string | null; busy: boolean }) {
  const calls = useData<{ items: ShopWebhook[] }>(url("/api/demo/shop/webhooks", { paymentIntent: payment }), () => (busy ? 2000 : null));
  useRestart(calls, busy);
  const items = calls.data?.items.slice(-50).reverse();
  return (
    <Section title="Webhooks the shop received, the newest 50" testId="shop-webhooks" actions={<Refresh list={calls} testId="shop-webhooks-refresh" />}>
      <ErrorBanner error={calls.error} testId="shop-webhooks-error" />
      {!items && !calls.error && <Empty>Loading…</Empty>}
      {items?.length === 0 && <Empty>None.</Empty>}
      {!!items?.length && (
        <Table head={["At", "Event", "Payment", "Event id", "Signature", "Answered"]}>
          {items.map((w, i) => (
            <tr key={i} data-testid="shop-webhook" data-payment-id={w.paymentIntent} data-type={w.type}>
              <Cell className="whitespace-nowrap tabular-nums">{dateTime(w.at)}</Cell>
              <Cell><Mono>{w.type}</Mono></Cell>
              <Cell><Mono>{w.paymentIntent}</Mono></Cell>
              <Cell><Mono>{w.eventId}</Mono></Cell>
              <Cell>{w.verified ? <StatusBadge tone="ok">verified</StatusBadge> : <StatusBadge tone="error">not verified</StatusBadge>}</Cell>
              <Cell className="whitespace-nowrap">{w.answered}{w.repeat && ", seen before"}</Cell>
            </tr>
          ))}
        </Table>
      )}
    </Section>
  );
}

function ShopRequests({ busy }: { busy: boolean }) {
  const requests = useData<{ items: ShopRequest[] }>("/api/demo/shop/requests?limit=50", () => (busy ? 2000 : null));
  useRestart(requests, busy);
  return (
    <Section title="Every request the shop's server received, newest first" testId="shop-requests" actions={<Refresh list={requests} testId="shop-requests-refresh" />}>
      <p className="mb-3 text-xs text-muted-foreground">As its request log would keep them. A card's number is in none: the customer types it into Copperbell's fields, and the shop gets a token.</p>
      <ErrorBanner error={requests.error} testId="shop-requests-error" />
      {!requests.data && !requests.error && <Empty>Loading…</Empty>}
      {requests.data?.items.length === 0 && <Empty>None.</Empty>}
      <ul className="max-h-[32rem] space-y-2 overflow-auto">
        {requests.data?.items.map((r, i) => (
          <li key={`${r.at} ${i}`} data-testid="shop-request" className="text-sm">
            <details className="rounded-md border">
              <summary className="cursor-pointer px-3 py-1.5 font-mono text-xs break-all focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring">{time(r.at)} {r.method} {r.path}</summary>
              <div className="space-y-2 px-3 pb-3">
                <pre tabIndex={0} aria-label="headers" className="overflow-auto font-mono text-xs">{Object.entries(r.headers).map(([k, v]) => `${k}: ${v}`).join("\n")}</pre>
                {r.body ? <JsonView text={r.body} label="Body" /> : <p className="text-xs text-muted-foreground">No body.</p>}
              </div>
            </details>
          </li>
        ))}
      </ul>
    </Section>
  );
}
