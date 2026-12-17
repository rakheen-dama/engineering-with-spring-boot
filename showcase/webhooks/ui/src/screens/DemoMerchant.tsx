import { useEffect, useState } from "react";
import { Hand, Play, Plus, Trash2, Store } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { ApiError, del, get, post, put } from "@/app/api";
import { useApp, useFacts, usePolling } from "@/app/context";
import { Empty, ErrorBanner, Mono, Section, StatusBadge } from "@/app/components";
import { verdictTone } from "@/app/badges";
import { money, short, time } from "@/app/format";
import { EVENT_TYPES, type HookView, type MirroredOrder, type ReceivedRequest, type Revenue, type Rule } from "@/app/types";

// The demo merchant: NOT the platform. It plays a merchant's own server, the one the webhooks go to, and can be
// made to fail, slow down or refuse the handshake on purpose. Reached through the gateway's demo route.

const DEFAULT_HOOK: Record<string, string> = { acct_demo: "shop", acct_other: "other" };

const EMPTY_RULE: Rule = { type: null, action: "fail", status: 503, times: null, retryAfter: null };

function describe(r: Rule): string {
  const what = r.action === "hold" ? `hold${r.status ? `, then answer ${r.status}` : ", then process"}` : `fail with ${r.status}`;
  const which = r.type ? ` ${r.type} only` : "";
  const many = r.times === null ? " always" : ` for the next ${r.times} request${r.times === 1 ? "" : "s"}`;
  const ra = r.retryAfter !== null ? `, Retry-After ${r.retryAfter}` : "";
  return `${what}${which}${many}${ra}`;
}

export function DemoMerchantScreen() {
  const { account, toast } = useApp();
  const [hook, setHook] = useState(DEFAULT_HOOK[account] ?? "shop");
  const [view, setView] = useState<HookView | null>(null);
  const [requests, setRequests] = useState<ReceivedRequest[]>([]);
  const [orders, setOrders] = useState<MirroredOrder[]>([]);
  const [revenue, setRevenue] = useState<Revenue | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [draft, setDraft] = useState<Rule>(EMPTY_RULE);
  const [secret, setSecret] = useState("");

  // Switching hooks: forget the previous hook's view, and keep the controls off until this one's has loaded, so
  // no action sends one hook's rules to another.
  useEffect(() => {
    setView(null);
    setRequests([]);
  }, [hook]);
  const ready = view?.name === hook;

  usePolling(
    async () => {
      try {
        const [v, r, o, rev] = await Promise.all([
          get<HookView>(`/api/demo-merchant/hooks/${hook}`, { background: true }),
          get<ReceivedRequest[]>(`/api/demo-merchant/hooks/${hook}/requests?limit=100`, { background: true }),
          get<MirroredOrder[]>(`/api/demo-merchant/accounts/${account}/orders`, { background: true }),
          get<Revenue>(`/api/demo-merchant/accounts/${account}/revenue`, { background: true }),
        ]);
        if (v.name !== hook) return;   // an answer for a hook we have left
        setView(v);
        setRequests(r);
        setOrders(o);
        setRevenue(rev);
        setError(null);
      } catch (e) {
        setError(e);
      }
    },
    1000,
    [hook, account],
  );

  const counts = requests.reduce<Record<string, number>>((m, r) => ({ ...m, [r.verdict.split(":")[0]]: (m[r.verdict.split(":")[0]] ?? 0) + 1 }), {});
  useFacts([
    { key: "verdicts", text: `hook "${hook}": ${Object.entries(counts).map(([k, n]) => `${n} ${k}`).join(", ") || "nothing received yet"}` },
    ...(view && view.held.length > 0 ? [{ key: "held", text: `${view.held.length} request(s) held: the platform's worker waits up to its 10 s timeout` }] : []),
    { key: "secrets", text: `verifying with ${view?.secrets.length ?? 0} secret(s); signatures are shown, keys are not` },
  ]);

  async function call(fn: () => Promise<unknown>, ok?: string) {
    try {
      await fn();
      if (ok) toast(ok, "ok");
      setView(await get<HookView>(`/api/demo-merchant/hooks/${hook}`));
    } catch (e) {
      toast(e instanceof ApiError ? e.detail : String(e), "error");
    }
  }
  const behave = (rules: Rule[], refuseChallenge: boolean) =>
    call(() => put(`/api/demo-merchant/hooks/${hook}/behaviour`, { rules, refuseChallenge }), "behaviour updated");

  return (
    <div className="space-y-4" data-testid="merchant" data-hook={ready ? hook : ""}>
      <div data-testid="merchant-banner" className="flex items-center gap-2 rounded-lg border border-warn/40 bg-warn/10 px-4 py-2.5 text-sm">
        <Store className="size-4 text-warn" />
        <span>
          <strong>This is the merchant's server, not the platform.</strong> It stands in for a merchant's own app: it verifies each webhook, applies it once, and books revenue.
        </span>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <Label htmlFor="hook">Hook</Label>
        {["shop", "other"].map((h) => (
          <Button key={h} size="sm" variant={hook === h ? "default" : "outline"} data-testid={`hook-${h}`} onClick={() => setHook(h)}>
            /hooks/{h}
          </Button>
        ))}
        <Input id="hook" aria-label="hook name" data-testid="hook-name" className="w-32" value={hook} onChange={(e) => setHook(e.target.value.toLowerCase().replace(/[^a-z0-9-]/g, ""))} />
      </div>
      <ErrorBanner error={error} />

      <div className="grid gap-4 lg:grid-cols-2">
        <Section title="Fault controls" testId="fault-controls">
          <div className="space-y-4">
            <div className="flex items-center justify-between gap-2">
              <label htmlFor="refuse" className="text-sm">Refuse the platform's challenge (verification fails)</label>
              <Switch id="refuse" data-testid="refuse-challenge" disabled={!ready} checked={view?.refuseChallenge ?? false} onCheckedChange={(on) => behave(view?.rules ?? [], on)} />
            </div>
            <div>
              <p className="mb-1.5 text-xs font-semibold uppercase tracking-wide text-muted-foreground">Rules (first match wins)</p>
              {view && view.rules.length === 0 && <p className="text-sm text-muted-foreground">None: every webhook is processed normally.</p>}
              <ul className="space-y-1.5">
                {view?.rules.map((r, i) => (
                  <li key={i} data-testid="rule" className="flex items-center justify-between gap-2 rounded-md bg-muted px-2 py-1 text-sm">
                    <span>{describe(r)}</span>
                    <button type="button" aria-label="remove rule" className="text-muted-foreground hover:text-error" onClick={() => behave(view.rules.filter((_, j) => j !== i), view.refuseChallenge)}>
                      <Trash2 className="size-4" />
                    </button>
                  </li>
                ))}
              </ul>
            </div>
            <form
              className="grid grid-cols-2 gap-2 sm:grid-cols-3"
              onSubmit={(e) => {
                e.preventDefault();
                behave([...(view?.rules ?? []), draft], view?.refuseChallenge ?? false);
              }}
            >
              <label className="text-xs">action
                <select data-testid="rule-action" className="mt-1 h-8 w-full rounded-md border bg-background px-2 text-sm" value={draft.action} onChange={(e) => setDraft({ ...draft, action: e.target.value as Rule["action"], status: e.target.value === "hold" ? null : draft.status ?? 503 })}>
                  <option value="fail">fail</option>
                  <option value="hold">hold (slow endpoint)</option>
                </select>
              </label>
              <label className="text-xs">status
                <Input data-testid="rule-status" className="mt-1 h-8" inputMode="numeric" placeholder={draft.action === "hold" ? "process" : "503"} value={draft.status ?? ""} onChange={(e) => setDraft({ ...draft, status: e.target.value ? Number(e.target.value) : null })} />
              </label>
              <label className="text-xs">times
                <Input data-testid="rule-times" className="mt-1 h-8" inputMode="numeric" placeholder="always" value={draft.times ?? ""} onChange={(e) => setDraft({ ...draft, times: e.target.value ? Number(e.target.value) : null })} />
              </label>
              <label className="text-xs">only type
                <select data-testid="rule-type" className="mt-1 h-8 w-full rounded-md border bg-background px-2 text-sm" value={draft.type ?? ""} onChange={(e) => setDraft({ ...draft, type: (e.target.value || null) as Rule["type"] })}>
                  <option value="">any</option>
                  {EVENT_TYPES.map((t) => <option key={t} value={t}>{t}</option>)}
                </select>
              </label>
              <label className="text-xs">Retry-After (s)
                <Input data-testid="rule-retry-after" className="mt-1 h-8" inputMode="numeric" placeholder="none" value={draft.retryAfter ?? ""} onChange={(e) => setDraft({ ...draft, retryAfter: e.target.value ? Number(e.target.value) : null })} />
              </label>
              <div className="flex items-end gap-2">
                <Button type="submit" size="sm" data-testid="add-rule" disabled={!ready}><Plus /> Add rule</Button>
                <Button type="button" size="sm" variant="outline" data-testid="clear-rules" disabled={!ready} onClick={() => behave([], view?.refuseChallenge ?? false)}>Clear</Button>
              </div>
            </form>
            <div className="rounded-md border p-3">
              <div className="flex items-center justify-between">
                <p className="text-sm font-medium">
                  <Hand className="mr-1 inline size-4" /> Held requests: <span data-testid="held-count">{view?.held.length ?? 0}</span>
                </p>
                <Button size="sm" variant="outline" data-testid="release" onClick={() => call(() => post(`/api/demo-merchant/hooks/${hook}/release`), "released")}>
                  <Play /> Release
                </Button>
              </div>
              <ul className="mt-2 space-y-1">
                {view?.held.map((h) => (
                  <li key={h.id} data-testid="held-request" className="text-xs text-muted-foreground">
                    {h.type} · <Mono>{short(h.webhookId, 14)}</Mono> · since {time(h.since)}
                  </li>
                ))}
              </ul>
            </div>
          </div>
        </Section>

        <Section title="Secrets it verifies with" testId="merchant-secrets">
          <ul className="space-y-1.5">
            {view?.secrets.length === 0 && <p className="text-sm text-muted-foreground">None: every webhook is rejected as a bad signature.</p>}
            {view?.secrets.map((s) => (
              <li key={s.fingerprint} data-testid="merchant-secret" data-fingerprint={s.fingerprint} className="flex items-center justify-between rounded-md bg-muted px-2 py-1">
                <Mono>{s.preview} · {s.fingerprint}</Mono>
                <Button size="sm" variant="ghost" data-testid="remove-secret" onClick={() => call(() => del(`/api/demo-merchant/hooks/${hook}/secrets/${s.fingerprint}`), "secret removed")}>
                  <Trash2 /> Remove
                </Button>
              </li>
            ))}
          </ul>
          <div className="mt-3 flex flex-wrap gap-2">
            <Input aria-label="secret" data-testid="secret-input" className="min-w-64 flex-1 font-mono text-xs" placeholder="whsec_…" value={secret} onChange={(e) => setSecret(e.target.value.trim())} />
            <Button size="sm" variant="outline" data-testid="add-secret" disabled={!secret} onClick={() => call(() => post(`/api/demo-merchant/hooks/${hook}/secrets`, { secret }), "secret added").then(() => setSecret(""))}>
              Add
            </Button>
            <Button size="sm" data-testid="use-only-secret" disabled={!secret} onClick={() => call(() => put(`/api/demo-merchant/hooks/${hook}/secrets`, { secrets: [secret] }), "now verifying with this secret only").then(() => setSecret(""))}>
              Use only this
            </Button>
          </div>
        </Section>
      </div>

      <Section title={`Requests received by /hooks/${hook}`} testId="received" actions={<Button size="sm" variant="ghost" data-testid="clear-requests" onClick={() => call(() => del(`/api/demo-merchant/hooks/${hook}/requests`))}>Clear log</Button>}>
        {requests.length === 0 ? (
          <Empty>Nothing received yet.</Empty>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead className="text-left text-xs text-muted-foreground">
                <tr>
                  <th className="py-1.5 pr-3 font-normal">time</th>
                  <th className="py-1.5 pr-3 font-normal">type</th>
                  <th className="py-1.5 pr-3 font-normal">webhook-id</th>
                  <th className="py-1.5 pr-3 font-normal">webhook-signature</th>
                  <th className="py-1.5 pr-3 font-normal">answer</th>
                  <th className="py-1.5 font-normal">verdict</th>
                </tr>
              </thead>
              <tbody>
                {requests.map((r) => (
                  <tr key={r.id} data-testid="received-row" data-type={r.type ?? ""} data-webhook-id={r.webhookId ?? ""} data-verdict={r.verdict} className="border-t">
                    <td className="py-2 pr-3 text-xs whitespace-nowrap">{time(r.at)}</td>
                    <td className="py-2 pr-3"><Mono>{r.type ?? "–"}</Mono></td>
                    <td className="py-2 pr-3"><Mono title={r.webhookId ?? ""}>{short(r.webhookId, 14)}</Mono></td>
                    <td className="max-w-56 truncate py-2 pr-3" title={r.headers["webhook-signature"]}>
                      <Mono testId="received-signature">{r.headers["webhook-signature"] ?? "–"}</Mono>
                    </td>
                    <td className="py-2 pr-3 font-mono text-xs">{r.status}</td>
                    <td className="py-2"><StatusBadge tone={verdictTone(r.verdict)} testId="verdict">{r.verdict}</StatusBadge></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Section>

      <div className="grid gap-4 lg:grid-cols-2">
        <Section title={`Orders as the merchant sees them (${account})`} testId="mirror">
          {orders.length === 0 ? (
            <Empty>No orders mirrored yet.</Empty>
          ) : (
            <table className="w-full text-sm">
              <tbody>
                {orders.map((o) => (
                  <tr key={o.orderId} data-testid="mirror-row" data-order-id={o.orderId} data-status={o.status} data-version={o.version} className="border-t first:border-t-0">
                    <td className="py-1.5 pr-3"><Mono title={o.orderId}>{short(o.orderId)}</Mono></td>
                    <td className="py-1.5 pr-3">{o.status}</td>
                    <td className="py-1.5">v{o.version}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </Section>
        <Section title="Revenue booked" testId="revenue">
          <p className="mb-2 text-sm">
            <span data-testid="revenue-count">{revenue?.count ?? 0}</span> entries, total{" "}
            <span className="font-mono" data-testid="revenue-total">{revenue?.totalCents ?? 0}</span> cents ({money(revenue?.totalCents ?? 0)})
          </p>
          <table className="w-full text-sm">
            <tbody>
              {revenue?.entries.map((e) => (
                <tr key={`${e.orderId}-${e.webhookId}`} data-testid="revenue-entry" data-order-id={e.orderId} data-amount={e.amountCents} className="border-t">
                  <td className="py-1.5 pr-3"><Mono title={e.orderId}>{short(e.orderId)}</Mono></td>
                  <td className="py-1.5 pr-3 font-mono">{e.amountCents}</td>
                  <td className="py-1.5"><Mono title={e.webhookId}>{short(e.webhookId, 14)}</Mono></td>
                </tr>
              ))}
            </tbody>
          </table>
        </Section>
      </div>
    </div>
  );
}
