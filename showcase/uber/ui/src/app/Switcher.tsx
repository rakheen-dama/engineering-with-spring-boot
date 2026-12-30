import { ChevronDown } from "lucide-react";
import { DropdownMenu } from "radix-ui";
import { cn } from "@/lib/utils";
import { useApp } from "./context";
import { focusRing, Notice, Quiet } from "./components";
import { inWords } from "../logic/apiError";
import type { Person } from "./types";

// Who is here: a stand-in for a sign-in.

const whoIs = (p: Person) => (p.role === "DRIVER" ? `drives a ${p.car}` : p.role === "DISPATCHER" ? "watches the searches" : "rides");

export function Switcher({ choose }: { choose: (person: Person) => void }) {
  const { client, me, people } = useApp();
  const items = people.data?.items ?? [];
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger data-testid="switcher" data-person={client.person} aria-label={`You are ${me?.name ?? client.person}. Be somebody else`} className={cn(focusRing, "flex min-h-10 min-w-0 cursor-pointer items-center gap-1 rounded px-2 font-semibold hover:bg-muted")}>
        <span className="max-w-24 truncate">{me?.name ?? client.person}</span> <ChevronDown className="size-4 shrink-0" aria-hidden />
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={4} className="z-50 max-h-[70vh] w-72 overflow-auto rounded border-2 border-foreground bg-popover p-1 text-popover-foreground">
          <DropdownMenu.RadioGroup value={client.person ?? ""}>
            {items.map((p) => (
              <DropdownMenu.RadioItem key={p.id} value={p.id} data-testid={`person-${p.id}`} onSelect={() => p.id !== client.person && choose(p)}
                className="cursor-pointer rounded-sm px-3 py-2 outline-none data-highlighted:bg-paint data-highlighted:text-on-paint">
                <span className="font-semibold">{p.name}</span>{p.id === client.person && ", you"}
                <span className="block text-sm">{whoIs(p)}</span>
              </DropdownMenu.RadioItem>
            ))}
          </DropdownMenu.RadioGroup>
          {items.length === 0 && <p className="px-3 py-2 text-sm">Nobody is here to choose yet.</p>}
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}

/** The first thing anybody sees: nothing here works for nobody. */
export function Welcome({ choose, lost }: { choose: (person: Person) => void; lost: boolean }) {
  const { people } = useApp();
  const items = people.data?.items ?? [];
  const groups = [["RIDER", "Riders"], ["DRIVER", "Drivers"], ["DISPATCHER", "Dispatch"]] as const;
  return (
    <section className="mx-auto max-w-5xl px-4 py-8 sm:px-6 sm:py-14">
      <h1 className="max-w-[18ch] font-sign text-5xl leading-[0.98] text-balance sm:text-7xl">A driver within a minute, or a clear no.</h1>
      <p className="mt-5 max-w-prose text-lg text-muted-foreground">Kerbline tells you the price before you ask, and it stays that price. Drivers are asked one at a time and have ten seconds to answer.</p>
      {lost && <div className="mt-6"><Notice tone="warn" testId="lost">Nobody here has the name this browser was used with. Choose again.</Notice></div>}
      <h2 className="mt-10 text-xl font-semibold">Who are you?</h2>
      {items.length ? (
        <div className="mt-4 grid gap-x-8 gap-y-6 md:grid-cols-3">
          {groups.map(([role, title]) => (
            <div key={role}>
              <h3 className="mb-2 text-muted-foreground">{title}</h3>
              <ul className="space-y-3">
                {items.filter((p) => p.role === role).map((p) => (
                  <li key={p.id}>
                    <button type="button" data-testid={`be-${p.id}`} onClick={() => choose(p)} className={cn(focusRing, "stone flex w-full cursor-pointer flex-col items-start rounded bg-stone px-4 pt-2.5 pb-3 text-left [--front:var(--stone-front)] hover:bg-paint hover:text-on-paint hover:[--front:var(--paint-front)]")}>
                      <span className="font-sign text-2xl leading-tight">{p.name}</span>
                      <span className="text-sm">{whoIs(p)}</span>
                    </button>
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </div>
      ) : people.error ? <div className="mt-4"><Notice tone="error">{inWords(people.error)} Asking again.</Notice></div> : <Quiet>{people.data ? "Nobody is here yet. They introduce themselves in a moment." : "Seeing who is here."}</Quiet>}
      <p className="mt-10 max-w-prose text-sm text-muted-foreground">This stands in for a sign-in: anyone who can open this page can be any of them. The map is drawn, and the names on it are made up.</p>
    </section>
  );
}
