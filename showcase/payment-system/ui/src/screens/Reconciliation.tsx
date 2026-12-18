import { useRef, useState } from "react";
import { FileCheck2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { ApiError, post } from "@/app/api";
import { DiscrepancyBadge, InquiryBadge, RunBadge } from "@/app/badges";
import { Cell, ErrorBanner, ListState, Mono, Pager, Refresh, Section, Select, Table } from "@/app/components";
import { useAction, useApp, usePage, type Paged } from "@/app/context";
import { dateTime, money, time, today, words } from "@/app/format";
import { link } from "@/app/hash";
import type { Discrepancy, Inquiry, SettlementRun, Side } from "@/app/types";

// The finance operator's screen: charges whose outcome isn't known yet, the network's settlement files, and where those
// and our own records disagree. Nothing here moves money.

export function ReconciliationScreen() {
  const [inquiryState, setInquiryState] = useState("open");
  const [discrepancyState, setDiscrepancyState] = useState("open");
  const wasRunning = useRef(false);
  const inquiries = usePage<Inquiry>("/api/operator/inquiries", { state: inquiryState }, (p) => (p.items.some((i) => i.state === "open") ? 2000 : null));
  const runs = usePage<SettlementRun>("/api/operator/settlement-runs", {}, (p) => {
    const running = p.items.some((r) => r.state === "running");
    if (wasRunning.current && !running) discrepancies.reload(true); // the run is over: what it found
    wasRunning.current = running;
    return running ? 1000 : null;
  });
  const discrepancies = usePage<Discrepancy>("/api/operator/discrepancies", { state: discrepancyState });

  return (
    <div className="space-y-4">
      <h1 className="sr-only">Reconciliation</h1>
      {/* One service answers all three: when it is down, say so once. */}
      <ErrorBanner error={inquiries.error || runs.error || discrepancies.error} />
      <Runs runs={runs} />
      <Discrepancies list={discrepancies} state={discrepancyState} setState={setDiscrepancyState} />
      <Section
        title="Payments waiting for an answer"
        testId="inquiries"
        actions={
          <>
            <Select label="Show" testId="inquiries-state" value={inquiryState} onChange={setInquiryState} options={[["open", "open"], ["resolved", "resolved"], ["gave_up", "gave up"], ["all", "all"]]} />
            <Refresh list={inquiries} testId="inquiries-refresh" />
          </>
        }
      >
        <ListState list={inquiries} empty={inquiryState === "open" ? "None: the network has answered for every charge." : "None."} />
        {!!inquiries.data?.items.length && (
          <Table head={["Payment", "Merchant", "Amount", "State", "Tries", "Next try", "Result", "Since"]}>
            {inquiries.data.items.map((i) => (
              <tr key={i.reference} data-testid="inquiry-row" data-payment-id={i.paymentIntent} data-state={i.state}>
                <Cell><Mono>{i.paymentIntent}</Mono></Cell>
                <Cell><Mono>{i.merchantId}</Mono></Cell>
                <Cell className="tabular-nums">{money(i.amount, i.currency)}</Cell>
                <Cell><InquiryBadge state={i.state} /></Cell>
                <Cell className="whitespace-nowrap tabular-nums">{i.attempts} of {i.maxAttempts}</Cell>
                <Cell className="tabular-nums">{i.state === "open" ? time(i.nextAt) : "–"}</Cell>
                <Cell>{i.result ? words(i.result) : "–"}</Cell>
                <Cell className="whitespace-nowrap tabular-nums">{dateTime(i.openedAt)}</Cell>
              </tr>
            ))}
          </Table>
        )}
        <Pager list={inquiries} testId="inquiries" />
      </Section>
    </div>
  );
}

function Runs({ runs }: { runs: Paged<SettlementRun> }) {
  const { toast } = useApp();
  const [chosen, setChosen] = useState<string | null>(null); // null: today, whatever day that is when it runs
  const start = useAction();
  const running = start.error instanceof ApiError && start.error.code === "settlement-running";
  return (
    <Section
      title="Settlement runs"
      testId="settlement-runs"
      actions={
        <form
          className="flex flex-wrap items-center gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            start.run(async () => {
              try {
                const run = await post<SettlementRun>("/api/operator/settlement-runs", chosen ? { date: chosen } : {});
                toast(`The file of ${run.date} is being matched`, "info");
              } finally {
                runs.reload();
              }
            });
          }}
        >
          <Label htmlFor="run-date" className="text-xs font-normal text-muted-foreground">Day (UTC)</Label>
          <Input id="run-date" data-testid="run-date" type="date" className="h-7 w-36 text-xs md:text-xs" max={today()} value={chosen ?? today()} onChange={(e) => setChosen(e.target.value && e.target.value !== today() ? e.target.value : null)} />
          <Button size="sm" type="submit" data-testid="run-settlement" disabled={start.busy}><FileCheck2 /> {chosen ? `Run the file of ${chosen}` : "Run today's file"}</Button>
          <Refresh list={runs} testId="runs-refresh" />
        </form>
      }
    >
      <div className="space-y-3">
        {running ? <p role="status" data-testid="run-error" className="rounded-md border border-info/40 bg-info/10 px-3 py-2 text-sm">That day's file is being matched already. It is in the list.</p> : <ErrorBanner error={start.error} testId="run-error" />}
        <ListState list={runs} empty="No file has been matched yet." />
        {!!runs.data?.items.length && (
          <Table head={["Day", "State", "Lines", "Matched", "Resolved", "Discrepancies", "Started", "By"]}>
            {runs.data.items.map((r) => (
              <tr key={r.id} data-testid="run-row" data-run-id={r.id} data-state={r.state}>
                <Cell className="whitespace-nowrap tabular-nums">{r.date}</Cell>
                <Cell><RunBadge state={r.state} />{r.error && <span className="ml-2 text-xs">{r.error === "card-network-unavailable" ? "the card network couldn't be reached" : r.error}</span>}</Cell>
                <Cell testId="run-lines" className="tabular-nums">{r.lines ?? "–"}</Cell>
                <Cell testId="run-matched" className="tabular-nums">{r.matched ?? "–"}</Cell>
                <Cell testId="run-resolved" className="tabular-nums">{r.resolved ?? "–"}</Cell>
                <Cell testId="run-discrepancies" className="tabular-nums">{r.discrepancies ?? "–"}</Cell>
                <Cell className="whitespace-nowrap tabular-nums">{dateTime(r.startedAt)}</Cell>
                <Cell>{r.startedBy}</Cell>
              </tr>
            ))}
          </Table>
        )}
        <Pager list={runs} testId="runs" />
        <p className="text-xs text-muted-foreground">Lines: in the network's file. Matched: both sides agree. Resolved: open charges the file settled.</p>
      </div>
    </Section>
  );
}

const SideText = ({ side, testId }: { side: Side | null; testId: string }) => (
  <span data-testid={testId} className="whitespace-nowrap">{side ? <><span className="tabular-nums">{money(side.amount, side.currency)}</span> {words(side.status)}</> : "no record"}</span>
);

function Discrepancies({ list, state, setState }: { list: Paged<Discrepancy>; state: string; setState: (s: string) => void }) {
  const [reviewing, setReviewing] = useState<Discrepancy | null>(null);
  return (
    <Section
      title="Discrepancies"
      testId="discrepancies"
      actions={
        <>
          <Select label="Show" testId="discrepancies-state" value={state} onChange={setState} options={[["open", "open"], ["closed", "closed"], ["all", "all"]]} />
          <Refresh list={list} testId="discrepancies-refresh" />
        </>
      }
    >
      <ListState list={list} testId="discrepancies-empty" empty={state === "open" ? "None: the network's records and ours agree." : "None."} />
      {!!list.data?.items.length && (
        <Table head={["What", "Payment", "Ours", "Theirs", "State", "Seen", "Review"]}>
          {list.data.items.map((d) => (
            <tr key={d.id} data-testid="discrepancy-row" data-discrepancy-id={d.id} data-payment-id={d.paymentIntent ?? ""} data-kind={d.kind} data-state={d.state}>
              <Cell testId="discrepancy-kind" className="font-medium whitespace-nowrap">{words(d.kind)}</Cell>
              <Cell>
                <Mono className="block">{d.paymentIntent ?? "none of ours"}</Mono>
                <a className="font-mono text-xs break-all text-primary hover:underline" href={link("ledger", { reference: d.reference })}>{d.reference}</a>
              </Cell>
              <Cell><SideText side={d.ours} testId="discrepancy-ours" /></Cell>
              <Cell><SideText side={d.theirs} testId="discrepancy-theirs" /></Cell>
              <Cell>
                <DiscrepancyBadge d={d} />
                {d.closedBecause && <span data-testid="discrepancy-closed-because" className="mt-1 block text-xs">{words(d.closedBecause)}</span>}
              </Cell>
              <Cell className="text-xs whitespace-nowrap tabular-nums">first {dateTime(d.firstSeenAt)}<br />last {dateTime(d.lastSeenAt)}</Cell>
              <Cell className="max-w-72 min-w-40">
                {d.review ? (
                  <span data-testid="discrepancy-review" className="text-sm break-words">
                    “{d.review.note}”
                    <span className="block text-xs text-muted-foreground">{d.review.by}, {dateTime(d.review.at)}</span>
                  </span>
                ) : d.state === "open" ? (
                  <Button size="sm" variant="outline" data-testid="review" onClick={() => setReviewing(d)}>Mark reviewed</Button>
                ) : "–"}
              </Cell>
            </tr>
          ))}
        </Table>
      )}
      <Pager list={list} testId="discrepancies" />
      {reviewing && <Review discrepancy={reviewing} close={() => setReviewing(null)} done={() => list.reload()} />}
    </Section>
  );
}

function Review({ discrepancy, close, done }: { discrepancy: Discrepancy; close: () => void; done: () => void }) {
  const { toast } = useApp();
  const [note, setNote] = useState("");
  const review = useAction();
  return (
    <Dialog open onOpenChange={(open) => !open && close()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Mark as reviewed</DialogTitle>
          <DialogDescription>
            {words(discrepancy.kind)}, {discrepancy.paymentIntent ?? discrepancy.reference}. The note stays with your name on it. It moves no money: the open item stays until the network settles it.
          </DialogDescription>
        </DialogHeader>
        <form
          className="space-y-3"
          onSubmit={(e) => {
            e.preventDefault();
            review.run(async () => {
              try {
                await post<Discrepancy>(`/api/operator/discrepancies/${discrepancy.id}/review`, { note: note.trim() });
                toast("Reviewed", "ok");
                close();
              } finally {
                done(); // also after a refusal: somebody else reviewed it, or it has closed
              }
            });
          }}
        >
          <div className="space-y-1.5">
            <Label htmlFor="review-note">Note</Label>
            <Textarea id="review-note" data-testid="review-note" maxLength={500} required value={note} onChange={(e) => setNote(e.target.value)} />
          </div>
          <ErrorBanner error={review.error} testId="review-error" />
          <DialogFooter>
            <Button type="button" variant="outline" onClick={close}>Close</Button>
            <Button type="submit" data-testid="review-save" disabled={review.busy || !note.trim()}>{review.busy ? "Saving…" : "Mark reviewed"}</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
