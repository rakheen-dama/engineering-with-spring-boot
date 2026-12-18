import { useEffect, useState, type ReactNode, type RefObject } from "react";
import { HelpCircle, RotateCw } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { AmountField, readOnly, useAmount } from "@/app/AmountField";
import { ApiError, call } from "@/app/api";
import type { Attempt, Phase } from "@/app/attempt";
import { ErrorBanner, Field, Link, linkStyle, Money } from "@/app/components";
import { useAction, useApp, useData, useFacts, useSettled, type Loaded } from "@/app/context";
import { HANDLE, money, plainAmount, time, typedHandle } from "@/app/format";
import { LiveFunding, methodText } from "@/app/funding";
import { storyPath } from "@/app/route";
import { KindIcon } from "@/app/Switcher";
import type { CashOut, FundingRequest, PaymentMethod, Person, TopUp, TransferAnswer, TransferRequest } from "@/app/types";
import { cn } from "@/lib/utils";

// The forms that move money. Each sends through an Attempt, which sees to it that nothing is paid twice.

export type FormName = "send" | "top-up" | "cash-out" | "link";

interface Forms {
  open: FormName | null;
  show: (form: FormName | null) => void;
  methods: Loaded<{ items: PaymentMethod[] }>;
  /** What opened the form gets the focus back. */
  opener: RefObject<HTMLElement | null>;
}

export function MoneyForms({ open, show, methods, opener }: Forms) {
  const { topUp, cashOut } = useApp();
  return (
    <Dialog open={open !== null} onOpenChange={(next) => !next && show(null)}>
      {/* A click beside the form doesn't throw away what was typed. */}
      <DialogContent data-testid={open ? `${open}-form` : undefined} className="max-h-[90vh] grid-cols-[minmax(0,1fr)] overflow-auto sm:max-w-md" onInteractOutside={(e) => e.preventDefault()} onCloseAutoFocus={() => opener.current?.focus()}>
        {open === "send" && <SendForm close={() => show(null)} />}
        {open === "top-up" && <FundingForm key="top-up" kind="top-up" attempt={topUp} methods={methods} show={show} />}
        {open === "cash-out" && <FundingForm key="cash-out" kind="cash-out" attempt={cashOut} methods={methods} show={show} />}
        {open === "link" && <LinkForm methods={methods} close={() => show(null)} />}
      </DialogContent>
    </Dialog>
  );
}

/** With its form open, an answer or a refusal is seen as soon as it is there. */
function useSeen({ phase, error, see }: Pick<Attempt<unknown, unknown>, "phase" | "error" | "see">) {
  const shown = phase === "answered" || (phase === "filling" && error !== null);
  useEffect(() => {
    if (shown) see();
  }, [shown, error, see]);
}

/** The second click of a double click on Send mustn't press what took its place. */
const once = (action: () => void) => (e: React.MouseEvent) => e.detail < 2 && action();

/** Nobody answered: the same request, under the same key, can be sent until somebody does. */
function Unanswered({ error, testId }: { error: ApiError | null; testId: string }) {
  if (!error?.noAnswer) return null;
  const nothingDone = error.code === "busy" || error.code === "wallet-unavailable";
  return (
    <div role="alert" data-testid={testId} data-code={error.code} className="flex items-start gap-2 rounded-md border border-warn/50 bg-warn/10 px-3 py-2 text-sm">
      <HelpCircle className="mt-0.5 size-4 shrink-0 text-warn" aria-hidden />
      <p>{nothingDone ? "Pennywell can't do this right now, and nothing has happened." : "We didn't get an answer."} Send again: it can't be paid twice.</p>
    </div>
  );
}

/** It was sent, and only this page knows its key. */
function NotKept({ attempt: { phase, kept } }: { attempt: Pick<Attempt<unknown, unknown>, "phase" | "kept"> }) {
  if (kept || (phase !== "sending" && phase !== "unanswered")) return null;
  return <p role="status" data-testid="not-kept" className="text-xs font-medium">This browser doesn't let the page store anything. Don't close or reload this page before there is an answer: it would forget this request, and sending it anew could do it twice.</p>;
}

function Submit({ phase, testId, children }: { phase: Phase; testId: string; children: ReactNode }) {
  return (
    <Button type="submit" size="lg" className="w-full" data-testid={testId} data-phase={phase} disabled={phase === "sending"}>
      {phase === "sending" ? "Sending…" : phase === "unanswered" ? <><RotateCw /> Send again</> : children}
    </Button>
  );
}

function SendForm({ close }: { close: () => void }) {
  const { payment } = useApp();
  useSeen(payment);
  if (payment.phase === "answered" && payment.answer) return <Paid answer={payment.answer} close={close} />;
  return <SendFields attempt={payment} />;
}

function SendFields({ attempt }: { attempt: Attempt<TransferRequest, TransferAnswer> }) {
  const locked = attempt.phase === "sending" || attempt.phase === "unanswered"; // sent again, it is the same payment
  const was = attempt.asked; // an earlier request without an answer, or refused while the form was closed
  const [to, setTo] = useState(was?.to ?? "");
  const [note, setNote] = useState(was?.note ?? "");
  const [tried, setTried] = useState(false);
  const amount = useAmount(1, was ? plainAmount(was.amount) : "");
  const handle = typedHandle(to);
  const wrong = HANDLE.test(handle) ? null : "A handle has 3 to 30 small letters, digits or dashes.";
  const settled = useSettled(handle);
  const found = useData<Person>(HANDLE.test(settled) && !locked ? `/api/people/${settled}` : null, undefined, { quiet: true, alone: true });
  const nobody = found.error instanceof ApiError && found.error.status === 404;
  useFacts(attempt.error?.problem.facts ?? []);

  return (
    <>
      <DialogHeader>
        <DialogTitle>Send money</DialogTitle>
        <DialogDescription>It arrives at once, and can't be taken back.</DialogDescription>
      </DialogHeader>
      <form
        noValidate
        className="space-y-4"
        onSubmit={(e) => {
          e.preventDefault();
          if (locked && attempt.asked) return void attempt.send(attempt.asked);
          setTried(true);
          amount.judge();
          if (wrong || amount.typed.cents === null) return;
          attempt.send({ to: handle, amount: amount.typed.cents, note: note.trim() || null });
        }}
      >
        <Field
          id="send-to"
          label="To"
          problem={tried ? wrong : null}
          hint={
            <span data-testid="payee" data-found={found.data ? found.data.handle : nobody ? "nobody" : undefined} aria-live="polite">
              {found.data && settled === handle ? <span className="flex items-center gap-1 font-medium text-foreground"><KindIcon kind={found.data.kind} /> <bdi className="min-w-0 break-words">{found.data.name}</bdi></span> : nobody && settled === handle ? "Nobody has this handle." : "The handle of a friend or a shop."}
            </span>
          }
        >
          {(aria) => <Input {...aria} data-testid="send-to" autoComplete="off" autoCapitalize="none" spellCheck={false} maxLength={31} placeholder="ben" readOnly={locked} className={readOnly} value={to} onChange={(e) => setTo(e.target.value)} />}
        </Field>
        <AmountField id="send-amount" amount={amount} locked={locked} />
        <Field id="send-note" label="Note (optional)" hint="They see it too.">
          {(aria) => <Textarea {...aria} data-testid="send-note" rows={2} maxLength={80} readOnly={locked} className={cn("field-sizing-fixed", readOnly)} value={note} onChange={(e) => setNote(e.target.value.replace(/[\r\n]+/g, " "))} />}
        </Field>
        <Unanswered error={attempt.error} testId="send-unanswered" />
        <NotKept attempt={attempt} />
        {attempt.phase === "filling" && <Refusal error={attempt.error} testId="send-error" />}
        <Submit phase={attempt.phase} testId="send-submit">Send{amount.typed.cents !== null && ` ${money(amount.typed.cents)}`}</Submit>
      </form>
    </>
  );
}

const Refusal = ({ error, testId }: { error: unknown; testId: string }) => <ErrorBanner error={error} testId={testId} what="Not done" />;

function Paid({ answer, close }: { answer: TransferAnswer; close: () => void }) {
  const { movement, replayed } = answer;
  useFacts(answer.facts);
  return (
    <div className="space-y-4" data-testid="send-result" data-movement-id={movement.id} data-replayed={replayed}>
      <DialogHeader>
        <DialogTitle>{replayed ? "Paid before" : "Paid"}</DialogTitle>
        <DialogDescription asChild>
          <div role="status" className="space-y-1 text-foreground">
            <p><Money cents={movement.amount} className="font-medium" /> to {movement.other?.name ?? "them"}{movement.note && <>, “<span className="break-words">{movement.note}</span>”</>}</p>
            <p data-testid="send-said">{replayed ? `Already paid at ${time(movement.occurredAt)}, not paid twice` : `Paid at ${time(movement.occurredAt)}. It has arrived.`}</p>
          </div>
        </DialogDescription>
      </DialogHeader>
      <div className="flex items-center gap-4">
        <Button type="button" variant="outline" data-testid="send-close" onClick={once(close)}>Done</Button>
        <Link to={`/movements/${movement.id}`} data-testid="send-movement" className={linkStyle}>See the payment</Link>
      </div>
    </div>
  );
}

const FUNDING = {
  "top-up": { title: "Top up", says: "From a linked card. The money is in your wallet once the card network says the charge went through.", method: "card", label: "From", least: 100, verb: "Top up", slow: "This can take up to 11 seconds." },
  "cash-out": { title: "Cash out", says: "To your bank. The amount is put on hold at once, so you can't spend it twice.", method: "bank", label: "To", least: 1, verb: "Cash out", slow: "Your bank is being asked. This can take up to 22 seconds." },
} as const;

function FundingForm({ kind, attempt, methods, show }: { kind: "top-up" | "cash-out"; attempt: Attempt<FundingRequest, TopUp> | Attempt<FundingRequest, CashOut>; methods: Loaded<{ items: PaymentMethod[] }>; show: (form: FormName | null) => void }) {
  const words = FUNDING[kind];
  useSeen(attempt);
  const usable = methods.data?.items.filter((m) => m.kind === words.method);
  const answer = attempt.phase === "answered" ? attempt.answer : null;
  return (
    <>
      <DialogHeader>
        <DialogTitle>{words.title}</DialogTitle>
        <DialogDescription>{words.says}</DialogDescription>
      </DialogHeader>
      {answer ? (
        <div className="space-y-4" data-testid={`${kind}-result`} data-repeated={attempt.repeated}>
          <LiveFunding first={answer}>
            {attempt.repeated && <p data-testid="repeated">You asked for this at {time(answer.createdAt)} already. It is the same one, not a second one.</p>}
          </LiveFunding>
          <div className="flex items-center gap-4">
            <Button type="button" variant="outline" data-testid={`${kind}-close`} onClick={once(() => show(null))}>Done</Button>
            <Link to={storyPath(answer.id)} data-testid={`${kind}-story`} className={linkStyle}>Follow it step by step</Link>
          </div>
        </div>
      ) : usable || attempt.asked ? (
        usable?.length || attempt.asked ? (
          <FundingFields kind={kind} attempt={attempt} methods={usable ?? []} />
        ) : (
          <div className="space-y-3">
            <p>You haven't linked a {words.method} yet.</p>
            <Button type="button" data-testid={`${kind}-link`} onClick={() => show("link")}>Link a {words.method}</Button>
          </div>
        )
      ) : methods.error ? (
        <ErrorBanner error={methods.error} what={`Your ${words.method}s`} testId="methods-error" />
      ) : (
        <p className="text-muted-foreground">Loading…</p>
      )}
    </>
  );
}

function FundingFields({ kind, attempt, methods }: { kind: "top-up" | "cash-out"; attempt: Attempt<FundingRequest, TopUp> | Attempt<FundingRequest, CashOut>; methods: PaymentMethod[] }) {
  const words = FUNDING[kind];
  const locked = attempt.phase === "sending" || attempt.phase === "unanswered";
  const was = attempt.asked; // an earlier request without an answer, or refused while the form was closed
  const [chosen, setChosen] = useState<string | null>(was?.paymentMethodId ?? null);
  const amount = useAmount(words.least, was ? plainAmount(was.amount) : "");
  const method = chosen ?? methods[0]?.id ?? "";
  useFacts(attempt.error?.problem.facts ?? []);
  return (
    <form
      noValidate
      className="space-y-4"
      onSubmit={(e) => {
        e.preventDefault();
        if (locked && attempt.asked) return void attempt.send(attempt.asked);
        amount.judge();
        if (amount.typed.cents === null || !method) return;
        attempt.send({ paymentMethodId: method, amount: amount.typed.cents });
      }}
    >
      <Field id={`${kind}-method`} label={words.label}>
        {(aria) => (
          <select
            {...aria}
            data-testid={`${kind}-method`}
            disabled={locked}
            value={method}
            onChange={(e) => setChosen(e.target.value)}
            className="h-8 w-full rounded-lg border border-input bg-background px-2 text-sm text-foreground focus-visible:outline-2 focus-visible:outline-ring disabled:bg-muted"
          >
            {methods.map((m) => <option key={m.id} value={m.id}>{methodText(m)}</option>)}
          </select>
        )}
      </Field>
      <AmountField id={`${kind}-amount`} amount={amount} locked={locked} />
      <Unanswered error={attempt.error} testId={`${kind}-unanswered`} />
      <NotKept attempt={attempt} />
      {attempt.phase === "filling" && <Refusal error={attempt.error} testId={`${kind}-error`} />}
      <Submit phase={attempt.phase} testId={`${kind}-submit`}>{words.verb}{amount.typed.cents !== null && ` ${money(amount.typed.cents)}`}</Submit>
      {attempt.phase === "sending" && <p role="status" className="text-xs text-muted-foreground">{words.slow}</p>}
    </form>
  );
}

const TEST_TOKENS = [
  { token: "test-card", text: "A card that works", last4: "4242" },
  { token: "test-card-declined", text: "A card that is always declined", last4: "0002" },
  { token: "test-bank", text: "A bank account", last4: "6789" },
] as const;

function LinkForm({ methods, close }: { methods: Loaded<{ items: PaymentMethod[] }>; close: () => void }) {
  const { toast, changed } = useApp();
  const [token, setToken] = useState<string>("test-card");
  const action = useAction();
  return (
    <>
      <DialogHeader>
        <DialogTitle>Link a card or bank</DialogTitle>
        <DialogDescription>In production the payment network's own form takes the number, and Pennywell never sees it. Here you choose one of the network's test ones.</DialogDescription>
      </DialogHeader>
      <form
        className="space-y-4"
        onSubmit={(e) => {
          e.preventDefault();
          action.run(async () => {
            const { status, body } = await call<PaymentMethod>("POST", "/api/payment-methods", { testToken: token });
            toast(status === 200 ? `${methodText(body)} was linked already` : `${methodText(body)} is linked`);
            changed();
            close();
          });
        }}
      >
        <fieldset className="space-y-2">
          <legend className="sr-only">Which one</legend>
          {TEST_TOKENS.map((t) => (
            <label key={t.token} className="flex items-center gap-2">
              <input type="radio" name="test-token" data-testid={`link-${t.token}`} checked={token === t.token} onChange={() => setToken(t.token)} />
              {t.text} <span className="font-mono text-xs text-muted-foreground">•••• {t.last4}</span>
              {methods.data?.items.some((m) => m.last4 === t.last4) && <span className="text-xs text-muted-foreground">linked</span>}
            </label>
          ))}
        </fieldset>
        <ErrorBanner error={action.error} testId="link-error" />
        <Button type="submit" data-testid="link-submit" disabled={action.busy}>{action.busy ? "Linking…" : "Link it"}</Button>
      </form>
    </>
  );
}
