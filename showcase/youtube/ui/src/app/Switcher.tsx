import { ChevronDown } from "lucide-react";
import { DropdownMenu } from "radix-ui";
import { Button } from "@/components/ui/button";
import { Failure, Quiet } from "./components";
import type { Live } from "./live";
import type { Page, Person } from "./types";

// Who sits at the page: a stand-in for a sign-in.

export const does = (p: Person) => (p.bench ? `makes clips at ${p.bench.name}` : "watches and learns");

export function Switcher({ people, person, choose }: { people: Person[]; person: Person | null; choose: (p: Person) => void }) {
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger asChild>
        <Button variant="outline" data-testid="switcher" aria-label={person ? `${person.name}: switch to somebody else` : "Choose who you are"}>
          {person?.name ?? "Choose"} <ChevronDown aria-hidden />
        </Button>
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={4} className="z-50 min-w-64 rounded-md border bg-popover p-1 text-popover-foreground shadow-md">
          <DropdownMenu.RadioGroup value={person?.id ?? ""}>
            {people.map((p) => (
              <DropdownMenu.RadioItem key={p.id} value={p.id} data-testid={`person-${p.id}`} onSelect={() => p.id !== person?.id && choose(p)}
                className="cursor-pointer rounded-sm px-3 py-2 text-sm outline-none data-highlighted:bg-muted data-[state=checked]:border-l-2 data-[state=checked]:border-primary">
                <span className="block font-medium">{p.name}</span>
                <span className="block text-muted-foreground">{does(p)}</span>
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
export function Welcome({ people, choose, lost }: { people: Live<Page<Person>>; choose: (p: Person) => void; lost: boolean }) {
  return (
    <section className="mx-auto max-w-3xl space-y-8 py-6 sm:py-12">
      <div className="space-y-3">
        <h1 className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl">Short how-to clips from small workshops</h1>
        <p className="max-w-prose text-lg text-muted-foreground">Watch a step at home, then carry on at the bench, on another device, from where you stopped.</p>
      </div>
      {lost && <p role="alert" data-testid="lost" className="text-sm font-medium">The person this page was used as isn't here any more. Choose again.</p>}
      <div className="space-y-3">
        <h2 className="font-semibold">Who are you today?</h2>
        {people.data ? (
          <ul className="grid gap-3 sm:grid-cols-2">
            {people.data.items.map((p) => (
              <li key={p.id}>
                <button type="button" data-testid={`be-${p.id}`} onClick={() => choose(p)} className="w-full cursor-pointer rounded-md border bg-card px-4 py-3 text-left hover:border-primary focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring">
                  <span className="block text-lg font-semibold">{p.name}</span>
                  <span className="text-sm text-muted-foreground">{does(p)}</span>
                </button>
              </li>
            ))}
          </ul>
        ) : people.error ? <Failure error={people.error} /> : <Quiet>Seeing who is here…</Quiet>}
        <p className="text-sm text-muted-foreground">This stands in for a sign-in: anyone who can open this page can be any of them.</p>
      </div>
    </section>
  );
}
