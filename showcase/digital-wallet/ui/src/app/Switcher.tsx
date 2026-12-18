import { useEffect, useRef, useState } from "react";
import { BookCheck, ChevronsUpDown, Store, UserPlus, UserRound } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { cn } from "@/lib/utils";
import { post, url } from "./api";
import { Empty, ErrorBanner, Field } from "./components";
import { useAction, useApp, useData, useSettled } from "./context";
import { HANDLE, typedHandle } from "./format";
import { remembers } from "./keep";
import type { Acting } from "./session";
import type { Person, PersonToActAs } from "./types";

// The account switcher: it stands in for a sign-in, so whoever opens this page can act as anyone. User ids stay in here.

type Switch = (acting: Acting) => void;

const asPerson = ({ userId, handle, name, kind }: PersonToActAs): Acting => ({ role: "person", userId, handle, name, kind });

export const KindIcon = ({ kind, className }: { kind: Person["kind"]; className?: string }) =>
  kind === "shop" ? <Store className={cn("size-4 shrink-0", className)} aria-hidden /> : <UserRound className={cn("size-4 shrink-0", className)} aria-hidden />;

export function AccountSwitcher({ switchTo }: { switchTo: Switch }) {
  const { acting } = useApp();
  return (
    <Dialog>
      <DialogTrigger asChild>
        <Button size="sm" variant="outline" data-testid="acting-as" data-role={acting?.role ?? "nobody"} data-handle={acting?.role === "person" ? acting.handle : undefined} className="max-w-72">
          {acting === null && "Choose who you are"}
          {acting?.role === "operator" && <><BookCheck /> Finance operator</>}
          {acting?.role === "person" && (
            <>
              <KindIcon kind={acting.kind} />
              <bdi className="truncate">{acting.name}</bdi>
              <span className="truncate font-normal text-muted-foreground">@{acting.handle}</span>
            </>
          )}
          <ChevronsUpDown aria-hidden />
          <span className="sr-only">, switch account</span>
        </Button>
      </DialogTrigger>
      <DialogContent className="max-h-[90vh] grid-cols-[minmax(0,1fr)] overflow-auto sm:max-w-md">
        <DialogHeader>
          <DialogTitle>Switch account</DialogTitle>
          <DialogDescription>It stands in for a sign-in, so that you can see both sides of a payment.</DialogDescription>
        </DialogHeader>
        <Choices switchTo={switchTo} />
      </DialogContent>
    </Dialog>
  );
}

/** Nobody is chosen yet. */
export function Chooser({ switchTo, lost }: { switchTo: Switch; lost: boolean }) {
  const { meta } = useApp();
  return (
    <section className="mx-auto max-w-md space-y-4 rounded-lg border bg-card p-5" aria-labelledby="chooser-title" data-testid="chooser">
      <h1 id="chooser-title" className="text-lg font-semibold">Who are you?</h1>
      {lost && <p role="status" data-testid="person-gone" className="rounded-md border border-info/40 bg-info/10 px-3 py-2 text-sm">The account this page remembered isn't there any more. Choose another one.</p>}
      {meta?.accountSwitcher === false ? (
        <p className="text-sm" data-testid="switcher-off">The account switcher is off here, and Pennywell has no sign-in of its own yet.</p>
      ) : (
        <>
          <p className="text-sm text-muted-foreground">Pennywell has no sign-in. Instead you choose whose wallet to open, or open a new one.</p>
          {!remembers() && <p role="status" className="rounded-md border border-warn/50 bg-warn/10 px-3 py-2 text-sm">This browser doesn't let the page store anything, so it can't remember who you are: after a reload you choose again.</p>}
          <Choices switchTo={switchTo} />
        </>
      )}
    </section>
  );
}

function Choices({ switchTo }: { switchTo: Switch }) {
  const { acting } = useApp();
  const [opening, setOpening] = useState(false);
  const [typed, setTyped] = useState("");
  const q = useSettled(typedHandle(typed), 200).slice(0, 30);
  const people = useData<{ items: PersonToActAs[] }>(opening ? null : url("/api/switcher/people", { q }), undefined, { alone: true });
  if (opening) return <OpenAccount switchTo={switchTo} back={() => setOpening(false)} />;
  return (
    <div className="space-y-3">
      <div className="flex flex-wrap gap-2">
        <Button type="button" data-testid="open-account" onClick={() => setOpening(true)}><UserPlus /> Open an account</Button>
        <Button type="button" variant="outline" data-testid="switch-operator" aria-pressed={acting?.role === "operator"} onClick={() => switchTo({ role: "operator" })}><BookCheck /> Finance operator</Button>
      </div>
      <div className="space-y-1.5">
        <Label htmlFor="switcher-search">Find a handle</Label>
        <Input id="switcher-search" data-testid="switcher-search" autoComplete="off" spellCheck={false} maxLength={31} placeholder="ada" value={typed} onChange={(e) => setTyped(e.target.value)} />
      </div>
      <ErrorBanner error={people.error} testId="switcher-error" />
      {!people.data && !people.error && <Empty>Loading…</Empty>}
      {people.data?.items.length === 0 && <Empty testId="switcher-empty">{q ? "Nobody's handle begins like that." : "Nobody has an account yet. Open the first one."}</Empty>}
      <ul className="max-h-72 overflow-auto">
        {people.data?.items.map((p) => (
          <li key={p.userId}>
            <button
              type="button"
              data-testid="switcher-person"
              data-handle={p.handle}
              aria-current={acting?.role === "person" && acting.handle === p.handle ? "true" : undefined}
              onClick={() => switchTo(asPerson(p))}
              className="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left hover:bg-muted focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring aria-[current]:bg-muted"
            >
              <KindIcon kind={p.kind} className="text-muted-foreground" />
              <bdi className="min-w-0 flex-1 truncate">{p.name}</bdi>
              <span className="truncate text-xs text-muted-foreground">@{p.handle}{p.kind === "shop" && ", shop"}</span>
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}

function OpenAccount({ switchTo, back }: { switchTo: Switch; back: () => void }) {
  const [handle, setHandle] = useState("");
  const [name, setName] = useState("");
  const [kind, setKind] = useState<Person["kind"]>("person");
  const [tried, setTried] = useState(false);
  const action = useAction();
  const here = useRef(false); // whoever has left this form doesn't want to become the one it opens
  useEffect(() => {
    here.current = true;
    return () => void (here.current = false);
  }, []);
  const wanted = typedHandle(handle);
  const problems = {
    handle: HANDLE.test(wanted) ? null : "3 to 30 small letters, digits or dashes.",
    name: name.trim() ? null : "Give it a name.",
  };
  return (
    <form
      noValidate
      className="space-y-3"
      data-testid="open-account-form"
      onSubmit={(e) => {
        e.preventDefault();
        setTried(true);
        if (problems.handle || problems.name) return;
        action.run(async () => {
          const opened = await post<PersonToActAs>("/api/people", { handle: wanted, name: name.trim(), kind });
          if (here.current) switchTo(asPerson(opened));
        });
      }}
    >
      <Field id="open-handle" label="Handle" hint="Others find you by it." problem={tried ? problems.handle : null}>
        {(aria) => <Input {...aria} data-testid="open-handle" autoFocus autoComplete="off" spellCheck={false} maxLength={31} value={handle} onChange={(e) => setHandle(e.target.value)} />}
      </Field>
      <Field id="open-name" label="Name" problem={tried ? problems.name : null}>
        {(aria) => <Input {...aria} data-testid="open-name" autoComplete="off" maxLength={80} value={name} onChange={(e) => setName(e.target.value)} />}
      </Field>
      <fieldset className="space-y-1.5">
        <legend className="mb-1.5 font-medium">What for</legend>
        <label className="flex items-center gap-2"><input type="radio" name="kind" data-testid="open-kind-person" checked={kind === "person"} onChange={() => setKind("person")} /> A person</label>
        <label className="flex items-center gap-2"><input type="radio" name="kind" data-testid="open-kind-shop" checked={kind === "shop"} onChange={() => setKind("shop")} /> A shop that many people pay at once</label>
        <p className="text-xs text-muted-foreground">It can't be changed later.</p>
      </fieldset>
      <ErrorBanner error={action.error} testId="open-error" />
      <div className="flex gap-2">
        <Button type="submit" data-testid="open-submit" disabled={action.busy}>{action.busy ? "Opening…" : "Open it"}</Button>
        <Button type="button" variant="outline" onClick={back}>Back</Button>
      </div>
    </form>
  );
}
