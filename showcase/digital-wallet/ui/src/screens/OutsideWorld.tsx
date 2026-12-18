import { useState } from "react";
import { Globe, MailCheck, Repeat2, Search, Undo2, Utensils, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { post, put, url } from "@/app/api";
import { Cell, Empty, ErrorBanner, Field, KeyValue, Money, Mono, Refresh, Section, StatusBadge, Table } from "@/app/components";
import { useAction, useApp, useData, type Loaded } from "@/app/context";
import { dateTime, HANDLE, money, plural, time, typedHandle, words } from "@/app/format";
import type { Tone } from "@/app/story";
import { FAULTS, type Charge, type CrowdRun, type Fault, type Faults, type NetworkEvent, type NetworkRecords, type Payout } from "@/app/types";
import { cn } from "@/lib/utils";

// The stand-in for everything around Pennywell: make the payment network misbehave, let a crowd pay, and see what each of
// them recorded, next to what our own screens say. Demo only, and for everybody: nobody has to be chosen.

export function OutsideWorldScreen() {
  const faults = useData<Faults>("/api/demo/network/faults", (f) => (f.loseNextEvent || f.repeatNextEvent || f.failNextPayout || f.overchargeNextCard || f.quiet ? 2000 : null));
  return (
    <div className="space-y-4">
      <p data-testid="outside-banner" className="flex items-center gap-2 rounded-md border border-dashed border-warn bg-warn/10 px-3 py-2 text-sm">
        <Globe className="size-4 shrink-0" aria-hidden />
        <span><strong>This is not Pennywell.</strong> A stand-in plays the payment network with its cards and banks, and a crowd of customers. In production none of it exists, and nor does this screen.</span>
      </p>
      <h1 className="text-lg font-semibold">Outside world</h1>
      <div className="grid items-start gap-4 lg:grid-cols-2">
        <FaultControls faults={faults} />
        <Crowd />
      </div>
      <Records misbehaving={!!faults.data && FAULTS.some((f) => faults.data![f])} />
    </div>
  );
}

const FAULT_WORDS: Record<Fault, [string, string]> = {
  quiet: ["Quiet", "The network does what it is asked, but answers nothing, and its events are lost. Until you switch it off."],
  loseNextEvent: ["Lose the next event", "It stays lost until you send it below."],
  repeatNextEvent: ["Send the next event twice, under two ids", "As networks do when they aren't sure that we heard."],
  failNextPayout: ["Fail the next payout", "The bank says no."],
  overchargeNextCard: ["Charge the next card 1.00 too much", "The network gets a sum wrong."],
};

function FaultControls({ faults }: { faults: Loaded<Faults> }) {
  const { toast, changed } = useApp();
  const [chosen, setChosen] = useState<Partial<Record<Fault, boolean>>>({}); // until the network has confirmed it
  const setting = useAction();
  const sending = useAction();
  const set = (fault: Fault, on: boolean) =>
    setting.run(async () => {
      setChosen({ [fault]: on });
      try {
        await put<Faults>("/api/demo/network/faults", { [fault]: on });
        await faults.reload(true);
      } finally {
        setChosen({});
      }
    });
  const lost = faults.data?.lostEvents ?? 0;
  return (
    <Section title="The payment network misbehaves" testId="faults" actions={<Refresh list={faults} testId="faults-refresh" />}>
      <div className="space-y-4">
        <ErrorBanner error={faults.error} testId="faults-error" />
        <ul className="space-y-3">
          {FAULTS.map((fault) => {
            const on = chosen[fault] ?? faults.data?.[fault] ?? false;
            return (
              <li key={fault} className="flex items-start gap-3">
                <Switch id={`fault-${fault}`} data-testid={`fault-${fault}`} aria-describedby={`fault-${fault}-says`} className="mt-0.5" checked={on} disabled={!faults.data || setting.busy} onCheckedChange={(next) => set(fault, next)} />
                <span className="text-sm">
                  <Label htmlFor={`fault-${fault}`}>{FAULT_WORDS[fault][0]} <span className={cn("font-normal", on ? "text-warn" : "text-muted-foreground")}>{on ? "on" : "off"}</span></Label>
                  <span id={`fault-${fault}-says`} className="text-xs text-muted-foreground">{FAULT_WORDS[fault][1]}</span>
                </span>
              </li>
            );
          })}
        </ul>
        <p className="text-xs text-muted-foreground">Apart from Quiet, each is for the next one only, and switches itself off.</p>
        <ErrorBanner error={setting.error} testId="set-fault-error" />
        <div className="flex flex-wrap items-center gap-3">
          <Button
            variant="outline"
            data-testid="send-lost-events"
            disabled={sending.busy || !faults.data}
            onClick={() =>
              sending.run(async () => {
                const { sent } = await post<{ sent: number }>("/api/demo/network/lost-events/send");
                toast(`${plural(sent, "lost event")} sent`);
                changed();
              })
            }
          >
            <MailCheck /> Send lost events now
          </Button>
          <span data-testid="lost-events" data-count={lost} className="text-sm">{plural(lost, "event")} lost</span>
        </div>
        <ErrorBanner error={sending.error} testId="send-lost-error" />
      </div>
    </Section>
  );
}

// ── the crowd ──

const runTone: Record<CrowdRun["state"], Tone> = { preparing: "info", paying: "info", finishing: "warn", done: "ok", failed: "error" };
const underWay = (run: CrowdRun) => run.state === "preparing" || run.state === "paying" || run.state === "finishing";

function Crowd() {
  const { acting, changed } = useApp();
  const me = acting?.role === "person" ? acting : null;
  const [shop, setShop] = useState(me?.kind === "shop" ? me.handle : "");
  const [one, setOne] = useState(me?.handle ?? "");
  const [two, setTwo] = useState("");
  const [tried, setTried] = useState<CrowdRun["kind"] | null>(null);
  const runs = useData<{ items: CrowdRun[] }>("/api/demo/crowd/runs", (r) => (r.items.some(underWay) ? 1000 : null));
  const start = useAction();
  const run = runs.data?.items[0];
  const ask = (body: object) =>
    start.run(async () => {
      try {
        await post<CrowdRun>("/api/demo/crowd/runs", body);
      } finally {
        changed();
      }
    });
  const wrong = (handle: string, kind: CrowdRun["kind"]) => (tried === kind && !HANDLE.test(typedHandle(handle)) ? "Type a handle." : null);
  const busy = start.busy || (!!run && underWay(run));
  return (
    <Section title="A crowd of customers" testId="crowd" actions={<Refresh list={runs} testId="crowd-refresh" />}>
      <div className="space-y-5">
        <form
          noValidate
          className="space-y-2"
          onSubmit={(e) => {
            e.preventDefault();
            setTried("lunch_rush");
            if (HANDLE.test(typedHandle(shop))) ask({ kind: "lunch_rush", shop: typedHandle(shop) });
          }}
        >
          <p className="text-sm">40 customers pay one shop 0.01 each time, as fast as they are answered, for 15 seconds.</p>
          <div className="flex flex-wrap items-end gap-3">
            <Field id="rush-shop" label="Shop" problem={wrong(shop, "lunch_rush")}>
              {(aria) => <Input {...aria} data-testid="rush-shop" autoComplete="off" spellCheck={false} maxLength={31} className="w-48" placeholder="a shop's handle" value={shop} onChange={(e) => setShop(e.target.value)} />}
            </Field>
            <Button type="submit" variant="outline" data-testid="rush-start" disabled={busy}><Utensils /> Lunch rush</Button>
          </div>
        </form>
        <form
          noValidate
          className="space-y-2"
          onSubmit={(e) => {
            e.preventDefault();
            setTried("back_and_forth");
            const people = [one, two].map(typedHandle);
            if (people.every((p) => HANDLE.test(p))) ask({ kind: "back_and_forth", people });
          }}
        >
          <p className="text-sm">Two people pay each other 1.00, 100 times each way, 32 at a time.</p>
          <div className="flex flex-wrap items-end gap-3">
            <Field id="back-one" label="One" problem={wrong(one, "back_and_forth")}>
              {(aria) => <Input {...aria} data-testid="back-one" autoComplete="off" spellCheck={false} maxLength={31} className="w-40" value={one} onChange={(e) => setOne(e.target.value)} />}
            </Field>
            <Field id="back-two" label="The other" problem={wrong(two, "back_and_forth")}>
              {(aria) => <Input {...aria} data-testid="back-two" autoComplete="off" spellCheck={false} maxLength={31} className="w-40" value={two} onChange={(e) => setTwo(e.target.value)} />}
            </Field>
            <Button type="submit" variant="outline" data-testid="back-start" disabled={busy}><Repeat2 /> Back and forth</Button>
          </div>
        </form>
        <ErrorBanner error={start.error} testId="crowd-error" />
        <ErrorBanner error={runs.error} what="The tally" testId="runs-error" />
        {run && <Tally run={run} />}
        {(runs.data?.items.length ?? 0) > 1 && (
          <details>
            <summary className="cursor-pointer text-sm text-muted-foreground">Earlier runs</summary>
            <Table head={["Started", "Who", "State", "Told paid", "The ledger"]}>
              {runs.data!.items.slice(1).map((r) => (
                <tr key={r.id} data-testid="earlier-run">
                  <Cell className="whitespace-nowrap tabular-nums">{dateTime(r.startedAt)}</Cell>
                  <Cell>{who(r)}</Cell>
                  <Cell>{r.state}</Cell>
                  <Cell className="tabular-nums">{money(r.told.paidAmount)}</Cell>
                  <Cell>{r.ledger ? (r.ledger.agrees ? "agrees" : "differs") : r.firstPaymentAt ? "couldn't be read" : "–"}</Cell>
                </tr>
              ))}
            </Table>
          </details>
        )}
      </div>
    </Section>
  );
}

const who = (run: CrowdRun) => (run.kind === "lunch_rush" ? `Lunch rush at @${run.shop}` : `@${run.people.join(" and @")}`);

/** What the customers were told, next to what the ledger says. */
function Tally({ run }: { run: CrowdRun }) {
  const { told, ledger } = run;
  const n = (value: number, testId: string) => <span data-testid={testId} data-count={value} className="tabular-nums">{value.toLocaleString("en-US")}</span>;
  return (
    <div data-testid="crowd-run" data-run-id={run.id} data-state={run.state} className="rounded-md border">
      <p className="flex flex-wrap items-center justify-between gap-2 border-b px-3 py-2 text-sm">
        <span className="font-medium">{who(run)}</span>
        <StatusBadge tone={runTone[run.state]} testId="crowd-state" status={run.state}>
          {{ preparing: "customers are topping up", paying: "paying", finishing: "waiting for the last answers", done: "done", failed: "failed" }[run.state]}
        </StatusBadge>
      </p>
      {run.error && <p role="alert" className="border-b px-3 py-2 text-sm">{run.error}</p>}
      <div className="grid gap-4 px-3 py-3 sm:grid-cols-2">
        <div>
          <h3 className="mb-2 text-xs font-semibold text-muted-foreground uppercase">What they were told</h3>
          <KeyValue
            rows={[
              ["Payments", n(told.payments, "told-payments")],
              ["Paid", <>{n(told.paid, "told-paid")} <span className="text-muted-foreground">({money(told.paidAmount)})</span></>],
              ["Waiting", n(told.waiting, "told-waiting")],
              ["Refused", n(told.refused, "told-refused")],
              ["Errors", n(told.failed, "told-failed")],
              ["Given up", n(told.givenUp, "told-given-up")],
              ["Sent again", n(told.retries, "told-retries")],
              ["Had been paid already", n(told.repeated, "told-repeated")],
            ]}
          />
        </div>
        <div data-testid="crowd-ledger" data-agrees={ledger?.agrees}>
          <h3 className="mb-2 text-xs font-semibold text-muted-foreground uppercase">What the ledger says</h3>
          {ledger ? (
            <div className="space-y-2 text-sm">
              <p>{run.kind === "lunch_rush" ? "The shop received" : "The two balances together changed by"} <Money cents={ledger.received} testId="ledger-received" className="font-medium" /></p>
              {ledger.agrees ? <StatusBadge tone="ok">agrees</StatusBadge> : underWay(run) ? <StatusBadge tone="info">still moving</StatusBadge> : <StatusBadge tone="error">differs</StatusBadge>}
            </div>
          ) : (
            <p className="text-sm text-muted-foreground">{run.firstPaymentAt ? "It couldn't be read when the run ended, and what they have now isn't this run's doing alone." : "Nothing has been paid yet."}</p>
          )}
          <p className="mt-3 text-xs text-muted-foreground tabular-nums">
            {run.firstPaymentAt && `First payment ${time(run.firstPaymentAt)}`}{run.endedAt && `, ended ${time(run.endedAt)}`}
          </p>
        </div>
      </div>
    </div>
  );
}

// ── what the network recorded ──

const recordTone: Record<Charge["status"] | Payout["status"], Tone> = { processing: "info", succeeded: "ok", paid: "ok", failed: "error", returned: "warn" };
const eventTone: Record<NetworkEvent["state"], Tone> = { waiting: "info", delivered: "ok", lost: "error", given_up: "error" };

function Records({ misbehaving }: { misbehaving: boolean }) {
  const [typed, setTyped] = useState("");
  const [reference, setReference] = useState("");
  const busy = (r: NetworkRecords) => misbehaving || [...r.charges, ...r.payouts].some((x) => x.status === "processing") || r.events.some((e) => e.state === "waiting");
  const records = useData<NetworkRecords>(url("/api/demo/network/records", { reference }), (r) => (busy(r) ? 2000 : null));
  const r = records.data;
  return (
    <Section title="What the network recorded" testId="records" actions={<Refresh list={records} testId="records-refresh" />}>
      <div className="space-y-5">
        <form
          className="flex flex-wrap items-center gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            setReference(typed.trim());
          }}
        >
          <Label htmlFor="records-reference">One top-up or cash-out only</Label>
          <Input id="records-reference" data-testid="records-reference" className="w-72 font-mono text-xs md:text-xs" maxLength={64} placeholder="tu_… or co_…" value={typed} onChange={(e) => setTyped(e.target.value)} />
          <Button type="submit" size="sm" variant="outline" data-testid="records-search"><Search /> Show</Button>
          {reference && <Button type="button" size="sm" variant="ghost" data-testid="records-all" onClick={() => { setTyped(""); setReference(""); }}><X /> Show all</Button>}
        </form>
        <ErrorBanner error={records.error} testId="records-error" />
        {!r && !records.error && <Empty>Loading…</Empty>}
        {r && (
          <>
            <Payouts items={r.payouts} />
            <Charges items={r.charges} />
            <Events items={r.events} />
          </>
        )}
        <p className="text-xs text-muted-foreground">The newest 50 of each.</p>
      </div>
    </Section>
  );
}

const title = "mb-1 text-sm font-medium";
const none = <p className="text-sm text-muted-foreground">None.</p>;

function Charges({ items }: { items: Charge[] }) {
  return (
    <div>
      <h3 className={title}>Charges to cards</h3>
      {items.length === 0 ? none : (
        <Table head={["Amount", "Status", "At", "For", "Charge"]} testId="charges">
          {items.map((c) => (
            <tr key={c.id} data-testid="charge" data-reference={c.reference} data-status={c.status}>
              <Cell><Money cents={c.amount} /></Cell>
              <Cell><Recorded item={c} /></Cell>
              <Cell className="whitespace-nowrap tabular-nums">{dateTime(c.createdAt)}</Cell>
              <Cell><Mono>{c.reference}</Mono></Cell>
              <Cell><Mono>{c.id}</Mono></Cell>
            </tr>
          ))}
        </Table>
      )}
    </div>
  );
}

function Payouts({ items }: { items: Payout[] }) {
  return (
    <div>
      <h3 className={title}>Payouts to banks</h3>
      {items.length === 0 ? none : (
        <Table head={["Amount", "Status", "At", "For", "Payout", ""]} testId="payouts">
          {items.map((p) => <PayoutRow key={p.id} payout={p} />)}
        </Table>
      )}
    </div>
  );
}

function PayoutRow({ payout: p }: { payout: Payout }) {
  const { toast, changed } = useApp();
  const back = useAction();
  return (
    <tr data-testid="payout" data-reference={p.reference} data-status={p.status}>
      <Cell><Money cents={p.amount} /></Cell>
      <Cell><Recorded item={p} /></Cell>
      <Cell className="whitespace-nowrap tabular-nums">{dateTime(p.createdAt)}</Cell>
      <Cell><Mono>{p.reference}</Mono></Cell>
      <Cell><Mono>{p.id}</Mono></Cell>
      <Cell>
        {p.status === "paid" && (
          <Button
            size="sm"
            variant="outline"
            data-testid="send-back"
            disabled={back.busy}
            onClick={() =>
              back.run(async () => {
                try {
                  await post<Payout>(`/api/demo/network/payouts/${p.id}/send-back`);
                  toast(`The bank sends back ${money(p.amount)}`);
                } finally {
                  changed(); // also after a refusal: it wasn't paid any more
                }
              })
            }
          >
            <Undo2 /> Send this payout back
          </Button>
        )}
        <ErrorBanner error={back.error} testId="send-back-error" />
      </Cell>
    </tr>
  );
}

const Recorded = ({ item }: { item: Charge | Payout }) => (
  <StatusBadge tone={recordTone[item.status] ?? "pending"} status={item.status}>{item.status}{item.failureCode ? ` (${words(item.failureCode)})` : ""}</StatusBadge>
);

function Events({ items }: { items: NetworkEvent[] }) {
  return (
    <div>
      <h3 className={title}>Events it sent us</h3>
      {items.length === 0 ? none : (
        <Table head={["Event", "State", "Tries", "Delivered", "For", "Id"]} testId="events">
          {items.map((e) => (
            <tr key={e.id} data-testid="event" data-reference={e.reference} data-state={e.state} data-type={e.type}>
              <Cell><Mono>{e.type}</Mono></Cell>
              <Cell><StatusBadge tone={eventTone[e.state] ?? "pending"} status={e.state}>{words(e.state)}</StatusBadge></Cell>
              <Cell className="tabular-nums">{e.attempts}</Cell>
              <Cell className="whitespace-nowrap tabular-nums">{dateTime(e.deliveredAt)}</Cell>
              <Cell><Mono>{e.reference}</Mono></Cell>
              <Cell><Mono>{e.id}</Mono></Cell>
            </tr>
          ))}
        </Table>
      )}
    </div>
  );
}
