import { ChevronDown } from "lucide-react";
import { DropdownMenu } from "radix-ui";
import { cn } from "@/lib/utils";
import { country } from "../logic/format";
import { isolated, visibleName } from "../logic/names";
import { Failure, focusRing, Mark, Name, Quiet } from "./components";
import type { Live } from "./live";
import type { Athlete, Items } from "./types";

// Who uses the phone: a stand-in for a sign-in.

export function Switcher({ people, me, choose }: { people: Athlete[]; me: string; choose: (id: string) => void }) {
  const person = people.find((p) => p.athleteId === me);
  const name = visibleName(person ?? { athleteId: me });
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger data-testid="switcher" data-athlete={me} aria-label={`${isolated(name)}: switch to somebody else`} className={cn(focusRing, "flex min-w-0 cursor-pointer items-center gap-1.5 rounded-full py-1 pr-2 pl-1 text-sm font-semibold hover:bg-muted")}>
        <Mark athleteId={me} className="h-6 w-7" /> <bdi className="max-w-24 truncate">{name}</bdi> <ChevronDown className="size-4 shrink-0" aria-hidden />
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={6} className="z-50 max-h-[70vh] w-64 overflow-auto rounded-lg border-2 border-foreground bg-popover p-1 text-popover-foreground">
          <DropdownMenu.RadioGroup value={me}>
            {people.map((p) => (
              <DropdownMenu.RadioItem key={p.athleteId} value={p.athleteId} data-testid={`person-${p.athleteId}`} onSelect={() => p.athleteId !== me && choose(p.athleteId)}
                className="flex cursor-pointer items-center gap-3 rounded px-2 py-2 text-sm outline-none data-highlighted:bg-muted data-[state=checked]:font-semibold">
                <Mark athleteId={p.athleteId} />
                <span className="min-w-0"><Name athlete={p} className="block" /><span className="block font-normal text-muted-foreground">{country(p.country)}</span></span>
              </DropdownMenu.RadioItem>
            ))}
          </DropdownMenu.RadioGroup>
          {people.length === 0 && <p className="px-3 py-2 text-sm text-muted-foreground">Nobody is here to choose yet.</p>}
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}

/** The first thing anybody sees: nothing here works for nobody. */
export function Welcome({ people, choose, lost }: { people: Live<Items<Athlete>>; choose: (id: string) => void; lost: boolean }) {
  return (
    <section className="mx-auto max-w-3xl space-y-8 py-4 sm:py-10">
      <div className="space-y-4">
        <h1 className="text-4xl leading-[1.05] font-bold tracking-tight text-balance sm:text-6xl">Press start, put the phone away, and the run is there afterwards.</h1>
        <p className="max-w-prose text-lg text-muted-foreground">Fellmark records runs and rides where the signal is poor. It writes them down on the phone first, and sends them when it can.</p>
      </div>
      {lost && <p role="alert" data-testid="lost" className="font-semibold">Nobody here has the name this phone was used with. Choose again.</p>}
      <div className="space-y-3">
        <h2 className="text-lg font-semibold">Whose phone is this?</h2>
        {people.data?.items.length ? (
          <ul className="grid border-t sm:grid-cols-2 sm:gap-x-8">
            {people.data.items.map((p) => (
              <li key={p.athleteId} className="border-b">
                <button type="button" data-testid={`be-${p.athleteId}`} onClick={() => choose(p.athleteId)} className={cn(focusRing, "flex w-full cursor-pointer items-center gap-4 py-3 text-left hover:bg-card")}>
                  <Mark athleteId={p.athleteId} className="h-10 w-12" />
                  <span className="min-w-0"><Name athlete={p} className="block text-lg font-semibold" /><span className="text-sm text-muted-foreground">{country(p.country)}</span></span>
                </button>
              </li>
            ))}
          </ul>
        ) : people.error ? <Failure error={people.error} /> : <Quiet>{people.data ? "Nobody is here yet. The companions introduce themselves in a moment." : "Seeing who is here."}</Quiet>}
        <p className="text-sm text-muted-foreground">This stands in for a sign-in: anyone who can open this page can be any of them.</p>
      </div>
    </section>
  );
}
