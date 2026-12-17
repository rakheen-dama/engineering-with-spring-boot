import { useState } from "react";
import { RotateCcw } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { ApiError, get, post } from "@/app/api";
import { useApp, useFacts, usePolling } from "@/app/context";
import { Empty, ErrorBanner, Mono, Section } from "@/app/components";
import { DeliveryStatusBadge } from "@/app/badges";
import { short, time } from "@/app/format";
import { go } from "@/app/hash";
import type { DeliveryPage, Endpoint, EndpointHealth } from "@/app/types";

// Dead letters: deliveries that ran out of attempts (DEAD) or were cancelled. Replay sends one again from attempt 1;
// not to an endpoint that answered 410 (it asked for nothing more). "Replay selected" replays each one in turn.

export function DeadLettersScreen() {
  const { account, toast } = useApp();
  const [page, setPage] = useState<DeliveryPage | null>(null);
  const [endpoints, setEndpoints] = useState<Endpoint[]>([]);
  const [health, setHealth] = useState<Record<string, EndpointHealth>>({});
  const [error, setError] = useState<unknown>(null);
  const [chosen, setChosen] = useState<number[]>([]);
  const [last, setLast] = useState<string | null>(null);

  usePolling(
    async () => {
      try {
        setPage(await get<DeliveryPage>(`/api/accounts/${account}/deliveries?status=DEAD,CANCELLED&limit=100`, { background: true }));
        setError(null);
      } catch (e) {
        setError(e);
      }
      get<Endpoint[]>(`/api/accounts/${account}/endpoints`, { background: true }).then(setEndpoints).catch(() => {});
      get<EndpointHealth[]>(`/api/accounts/${account}/endpoint-health`, { background: true })
        .then((h) => setHealth(Object.fromEntries(h.map((x) => [x.endpointId, x]))))
        .catch(() => {});
    },
    2000,
    [account],
  );

  useFacts(last ? [{ key: "replay", text: last }] : []);

  async function replay(id: number): Promise<boolean> {
    try {
      const r = await post<{ note: string }>(`/api/accounts/${account}/deliveries/${id}/replay`);
      setLast(`delivery #${id} ${r.note}`);
      return true;
    } catch (e) {
      toast(`#${id}: ${e instanceof ApiError ? e.detail : String(e)}`, "error");
      return false;
    }
  }

  const items = page?.items ?? [];
  const url = (id: string) => endpoints.find((e) => e.id === id)?.url ?? short(id);
  return (
    <Section
      title="Dead letters"
      testId="dead-letters"
      actions={
        <Button
          size="sm"
          data-testid="replay-selected"
          disabled={chosen.length === 0}
          onClick={async () => {
            let ok = 0;
            for (const id of chosen) if (await replay(id)) ok++;
            toast(`Replayed ${ok} of ${chosen.length}`, ok === chosen.length ? "ok" : "error");
            setChosen([]);
          }}
        >
          <RotateCcw /> Replay selected ({chosen.length})
        </Button>
      }
    >
      <ErrorBanner error={error} />
      {page && items.length === 0 && <Empty>No dead letters. Deliveries land here after their last attempt fails.</Empty>}
      <table className="w-full text-sm">
        <thead className="text-left text-xs text-muted-foreground">
          <tr>
            <th className="w-8 py-1.5" />
            <th className="py-1.5 pr-3 font-normal">event</th>
            <th className="py-1.5 pr-3 font-normal">endpoint</th>
            <th className="py-1.5 pr-3 font-normal">status</th>
            <th className="py-1.5 pr-3 font-normal">reason</th>
            <th className="py-1.5 pr-3 font-normal">attempts</th>
            <th className="py-1.5 pr-3 font-normal">ended</th>
            <th className="py-1.5 font-normal" />
          </tr>
        </thead>
        <tbody>
          {items.map((d) => {
            const gone = health[d.endpointId]?.gone ?? false;
            return (
              <tr key={d.id} data-testid="dead-letter-row" data-delivery-id={d.id} data-event-type={d.eventType} data-status={d.status} className="border-t">
                <td className="py-2">
                  <Checkbox
                    aria-label={`select delivery ${d.id}`}
                    disabled={gone}
                    checked={chosen.includes(d.id)}
                    onCheckedChange={(on) => setChosen((c) => (on ? [...c, d.id] : c.filter((x) => x !== d.id)))}
                  />
                </td>
                <td className="py-2 pr-3"><Mono>{d.eventType}</Mono></td>
                <td className="max-w-48 truncate py-2 pr-3" title={url(d.endpointId)}><Mono>{url(d.endpointId)}</Mono></td>
                <td className="py-2 pr-3"><DeliveryStatusBadge status={d.status} /></td>
                <td className="py-2 pr-3" data-testid="dead-letter-reason">{d.lastOutcome ?? "–"}</td>
                <td className="py-2 pr-3">{d.attempts}</td>
                <td className="py-2 pr-3 text-xs text-muted-foreground">{time(d.finishedAt)}</td>
                <td className="py-2 text-right whitespace-nowrap">
                  <Button
                    size="sm"
                    variant="outline"
                    data-testid="replay"
                    disabled={gone}
                    title={gone ? "the endpoint answered 410 Gone: it asked to receive nothing more" : "send again from attempt 1"}
                    onClick={async () => {
                      if (await replay(d.id)) {
                        toast(`Delivery #${d.id} replayed`, "ok");
                        setPage((p) => (p ? { ...p, items: p.items.filter((x) => x.id !== d.id) } : p));
                      }
                    }}
                  >
                    <RotateCcw /> Replay
                  </Button>
                  {gone && <p className="mt-1 text-xs text-error" data-testid="replay-disabled-reason">endpoint answered 410</p>}
                  <button type="button" className="ml-2 text-xs text-primary hover:underline" onClick={() => go("deliveries", { endpointId: d.endpointId })}>
                    log
                  </button>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </Section>
  );
}
