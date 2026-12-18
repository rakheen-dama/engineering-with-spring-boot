import { ArrowRight } from "lucide-react";
import { ApiError } from "@/app/api";
import { Empty, ErrorBanner, KeyValue, Money, Mono, Name, Refresh, Section, StatusBadge } from "@/app/components";
import { useData, useFacts, useNews } from "@/app/context";
import { dateTime, money, time } from "@/app/format";
import { Explained, FundingBadge, Method } from "@/app/funding";
import { isCashOut, isOpen, learned, movementSaid, said, stepWord, strip, type InOrOut } from "@/app/story";
import type { Entry, Movement, MovementDetails, MovementWithEntries } from "@/app/types";
import { cn } from "@/lib/utils";

// One payment, top-up or cash-out: its steps, how we learned how it ended, and what the ledger wrote for it. It opens from
// any of its movements, or from the top-up or cash-out itself, which may have no movement yet.

export function StoryScreen({ kind, id }: { kind: "movements" | "top-ups" | "cash-outs"; id: string }) {
  return kind === "movements" ? <FromMovement id={id} /> : <FromFunding path={`/api/${kind}/${encodeURIComponent(id)}`} />;
}

const oldestFirst = (all: MovementWithEntries[]) => [...all].sort((a, b) => Date.parse(a.movement.occurredAt) - Date.parse(b.movement.occurredAt));

function FromMovement({ id }: { id: string }) {
  const details = useData<MovementDetails>(`/api/movements/${encodeURIComponent(id)}`);
  const d = details.data;
  const reference = d?.movement.reference;
  const funding = useFunding(reference ? `/api/${reference.startsWith("co_") ? "cash-outs" : "top-ups"}/${reference}` : null);
  if (!d) return <NotShown error={details.error} />;
  return (
    <div className="space-y-4" data-testid="story" data-movement-id={d.movement.id} data-reference={reference ?? undefined}>
      {reference ? (
        <FundingStory item={funding.data} error={funding.error} reload={funding} title={movementSaid(d.movement).what} />
      ) : (
        <TransferStory movement={d.movement} />
      )}
      <Entries all={oldestFirst([...d.related, d])} current={d.movement.id} />
    </div>
  );
}

function FromFunding({ path }: { path: string }) {
  const funding = useFunding(path);
  const item = funding.data;
  const latest = item?.steps.filter((step) => step.movementId).at(-1)?.movementId; // the others are related to it
  const ledger = useData<MovementDetails>(latest ? `/api/movements/${latest}` : null);
  if (!item) return <NotShown error={funding.error} />;
  return (
    <div className="space-y-4" data-testid="story" data-reference={item.id}>
      <FundingStory item={item} error={funding.error} reload={funding} title={isCashOut(item) ? "Cash-out" : "Top-up"} />
      {ledger.data ? <Entries all={oldestFirst([...ledger.data.related, ledger.data])} /> : (
        <Section title="In the ledger" testId="entries">
          <ErrorBanner error={ledger.error} testId="entries-error" />
          {!ledger.error && <Empty testId="entries-none">{latest ? "Loading…" : isOpen(item) ? "Nothing has moved yet." : "Nothing moved for it."}</Empty>}
        </Section>
      )}
    </div>
  );
}

function NotShown({ error }: { error: unknown }) {
  if (!error) return <Empty>Loading…</Empty>;
  return error instanceof ApiError && error.status === 404 ? (
    <ErrorBanner error={error} what="There is nothing here that is yours" testId="story-error" />
  ) : (
    <ErrorBanner error={error} testId="story-error" />
  );
}

function useFunding(path: string | null) {
  const funding = useData<InOrOut>(path, (item) => (isOpen(item) ? 2000 : null));
  useNews(funding.data ? [funding.data] : undefined);
  useFacts(funding.data?.facts ?? []);
  return funding;
}

function TransferStory({ movement: m }: { movement: Movement }) {
  const { what, word, tone } = movementSaid(m);
  return (
    <Section title={what} testId="steps" actions={<StatusBadge tone={tone} testId="story-status" status={word}>{word}</StatusBadge>}>
      <div className="space-y-4">
        <p className="text-3xl font-semibold"><Money cents={m.effect} sign testId="story-effect" /></p>
        <Strip done={[{ step: "paid", at: m.occurredAt }]} ahead={[]} word={(s) => s} />
        <p className="text-sm">A payment between two wallets happens in one step: it left one and reached the other at the same moment.</p>
        <KeyValue
          rows={[
            [m.effect < 0 ? "To" : "From", m.other ? <><Name className="[overflow-wrap:anywhere]">{m.other.name}</Name> <span className="font-mono text-xs text-muted-foreground">@{m.other.handle}</span></> : "–"],
            ["Note", <span key="n" data-testid="story-note" className="break-words">{m.note ?? "–"}</span>],
            ["At", <span key="a" className="tabular-nums">{dateTime(m.occurredAt)}</span>],
            ["Movement", <Mono key="m">{m.id}</Mono>],
          ]}
        />
      </div>
    </Section>
  );
}

function FundingStory({ item, error, reload, title }: { item: InOrOut | null; error: unknown; reload: ReturnType<typeof useFunding>; title: string }) {
  return (
    <Section title={title} testId="steps" actions={<>{item && <FundingBadge item={item} testId="story-status" />}<Refresh list={reload} testId="story-refresh" /></>}>
      <div className="space-y-4">
        <ErrorBanner error={error} what="Where it stands" testId="steps-error" />
        {!item && !error && <Empty>Loading…</Empty>}
        {item && (
          <>
            <p className="text-3xl font-semibold"><Money cents={item.amount} testId="story-amount" /></p>
            <Strip {...strip(item)} word={(s) => stepWord(item, s)} tone={said(item).tone} />
            <div aria-live="polite"><Explained item={item} testId="story-explained" /></div>
            <KeyValue
              rows={[
                ["How we learned it", <Learned key="l" item={item} />],
                [isCashOut(item) ? "To" : "From", <Method key="m" method={item.paymentMethod} />],
                ["Asked for", <span key="a" className="tabular-nums">{dateTime(item.createdAt)}</span>],
                [isCashOut(item) ? "Cash-out" : "Top-up", <Mono key="i">{item.id}</Mono>],
              ]}
            />
          </>
        )}
      </div>
    </Section>
  );
}

function Learned({ item }: { item: InOrOut }) {
  const { word, text } = learned(item.learnedBy);
  return <span data-testid="learned-by" data-learned-by={item.learnedBy ?? ""}><span className="font-medium">{word}</span>: {text}</span>;
}

/** What has happened, each with the server's time, and what comes next while it is under way. */
function Strip({ done, ahead, word, tone = "ok" }: { done: { step: string; at: string }[]; ahead: string[]; word: (step: string) => string; tone?: string }) {
  return (
    <ol className="flex flex-wrap items-stretch gap-2" aria-label="steps" data-testid="strip">
      {done.map((s, i) => {
        const last = i === done.length - 1;
        return (
          <li key={`${s.step} ${s.at}`} className="flex items-center gap-2">
            {i > 0 && <ArrowRight className="size-4 text-muted-foreground" aria-hidden />}
            <span
              data-testid="step"
              data-step={s.step}
              aria-current={last ? "step" : undefined}
              className={cn("rounded-md border px-2.5 py-1 text-sm", last ? "border-2 font-medium" : "bg-muted", last && { ok: "border-ok", warn: "border-warn", error: "border-error", info: "border-info", pending: "border-pending" }[tone])}
            >
              {word(s.step)}
              <span className="block text-xs font-normal text-muted-foreground tabular-nums" title={dateTime(s.at)}>{time(s.at)}</span>
            </span>
          </li>
        );
      })}
      {ahead.map((step) => (
        <li key={step} className="flex items-center gap-2">
          <ArrowRight className="size-4 text-muted-foreground" aria-hidden />
          <span data-testid="step-ahead" data-step={step} className="rounded-md border border-dashed px-2.5 py-1 text-sm text-muted-foreground">
            {word(step)}
            <span className="block text-xs">still to come</span>
          </span>
        </li>
      ))}
    </ol>
  );
}

/** Double entry, as the ledger wrote it: what each movement took, what it gave, and that the two cancel out. */
function Entries({ all, current }: { all: MovementWithEntries[]; current?: string }) {
  return (
    <Section title="In the ledger" testId="entries">
      <div className="space-y-4">
        <p className="text-sm text-muted-foreground">Money is never made or lost: every movement takes from one account what it gives to another.</p>
        {all.map(({ movement, entries }) => <EntryTable key={movement.id} movement={movement} entries={entries} current={all.length > 1 && movement.id === current} />)}
      </div>
    </Section>
  );
}

function EntryTable({ movement: m, entries, current }: { movement: Movement; entries: Entry[]; current: boolean }) {
  const sides = [
    { title: "Taken from", entries: entries.filter((e) => e.amount < 0) },
    { title: "Given to", entries: entries.filter((e) => e.amount > 0) },
  ];
  const sum = entries.reduce((total, e) => total + e.amount, 0);
  return (
    <section data-testid="movement-entries" data-movement-id={m.id} data-kind={m.kind} aria-label={movementSaid(m).what} className={cn("rounded-md border", current && "border-primary")}>
      <h3 className="flex flex-wrap justify-between gap-2 border-b px-3 py-1.5 text-sm">
        <span className="min-w-0 font-medium [overflow-wrap:anywhere]">{movementSaid(m).what}{current && <span className="font-normal text-muted-foreground"> (this one)</span>}</span>
        <span className="text-xs text-muted-foreground tabular-nums">{dateTime(m.occurredAt)}</span>
      </h3>
      <div className="grid grid-cols-2 divide-x">
        {sides.map((side) => (
          <div key={side.title} className="min-w-0 px-3 py-2">
            <p className="mb-1 text-xs text-muted-foreground">{side.title}</p>
            <ul className="space-y-1 text-sm">
              {side.entries.map((e) => (
                <li key={e.account} data-testid="entry" data-account={e.account} className="flex flex-wrap justify-between gap-x-3">
                  <bdi className="min-w-0 [overflow-wrap:anywhere]">{e.account}</bdi>
                  <Money cents={e.amount} sign testId="entry-amount" />
                </li>
              ))}
            </ul>
          </div>
        ))}
      </div>
      <p className="border-t px-3 py-1.5 text-right text-sm">
        Sum <Money cents={sum} testId="entries-sum" className="font-medium" />
        {sum !== 0 && <span className="ml-2 text-error">should be {money(0)}</span>}
      </p>
    </section>
  );
}
