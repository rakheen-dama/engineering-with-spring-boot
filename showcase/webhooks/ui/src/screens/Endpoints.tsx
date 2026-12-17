import { useState } from "react";
import { Plug, Plus, RefreshCw, ShieldCheck, Ban, KeyRound } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Checkbox } from "@/components/ui/checkbox";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { ApiError, get, post } from "@/app/api";
import { useApp, useFacts, usePolling } from "@/app/context";
import { CopyButton, Empty, ErrorBanner, KeyValue, Mono, Section } from "@/app/components";
import { EndpointStatusBadge, HealthBadge } from "@/app/badges";
import { dateTime, time } from "@/app/format";
import { go } from "@/app/hash";
import { EVENT_TYPES, type Endpoint, type EndpointHealth, type EventType, type Registration, type Rotation } from "@/app/types";

// Endpoints: the account's webhook URLs (subscription-service) next to what delivery-service knows about each one
// (its copy's version, the circuit breaker, gone). A secret is shown once, right after register or rotate.

const DEFAULT_HOOK: Record<string, string> = { acct_demo: "shop", acct_other: "other" };

export function EndpointsScreen() {
  const { account, meta, toast } = useApp();
  const [endpoints, setEndpoints] = useState<Endpoint[] | null>(null);
  const [health, setHealth] = useState<Record<string, EndpointHealth>>({});
  const [listError, setListError] = useState<unknown>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const [shownSecret, setShownSecret] = useState<{ endpointId: string; secret: string; note: string } | null>(null);

  const [url, setUrl] = useState("");
  const [types, setTypes] = useState<EventType[]>([...EVENT_TYPES]);
  const [hook, setHook] = useState(DEFAULT_HOOK[account] ?? "shop");
  const [formError, setFormError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  usePolling(
    async () => {
      try {
        setEndpoints(await get<Endpoint[]>(`/api/accounts/${account}/endpoints`, { background: true }));
        setListError(null);
      } catch (e) {
        setListError(e);
      }
      try {
        const h = await get<EndpointHealth[]>(`/api/accounts/${account}/endpoint-health`, { background: true });
        setHealth(Object.fromEntries(h.map((x) => [x.endpointId, x])));
      } catch {
        /* delivery-service down: the list still shows */
      }
    },
    2000,
    [account],
  );

  const current = endpoints?.find((e) => e.id === selected) ?? null;
  const h = current ? health[current.id] : undefined;
  const lag = current && h ? current.version - h.replicaVersion : null;

  useFacts(
    current
      ? [
          ...(h
            ? [
                {
                  key: "replica",
                  text: `delivery-service's copy of this endpoint: v${h.replicaVersion} (source v${current.version}: ${lag === 0 ? "current" : `${lag} behind`})`,
                },
              ]
            : [{ key: "replica", text: "delivery-service has no copy of this endpoint yet (it arrives through webhook.subscriptions)" }]),
          ...(h?.state === "OPEN"
            ? [{ key: "circuit", text: `circuit open: ${h.consecutiveFailures} consecutive failures, probe at ${time(h.openUntil)}` }]
            : []),
          ...(h && h.state === "FAILING" ? [{ key: "circuit", text: `${h.consecutiveFailures} consecutive failure(s); the circuit opens at 5` }] : []),
          ...(h ? [{ key: "queue", text: `${h.pending} pending, ${h.inFlight} in flight to this endpoint` }] : []),
          ...(current.previousSecretExpiresAt
            ? [{ key: "rotation", text: `rotation overlap: both secrets sign until ${dateTime(current.previousSecretExpiresAt)}` }]
            : []),
        ]
      : [],
  );

  async function register(targetUrl: string, viaDemo: boolean) {
    setBusy(true);
    setFormError(null);
    try {
      const reg = await post<Registration>(`/api/accounts/${account}/endpoints`, { url: targetUrl, eventTypes: types });
      // The endpoint exists and its secret is shown only now: keep both before anything else can fail.
      const kept = "store it now: it is not shown again";
      setShownSecret(reg.secret ? { endpointId: reg.endpoint.id, secret: reg.secret, note: kept } : null);
      setSelected(reg.endpoint.id);
      setEndpoints((list) => [...(list ?? []).filter((e) => e.id !== reg.endpoint.id), reg.endpoint]);
      setUrl("");
      if (viaDemo && reg.secret) {
        // Two calls to two parties: the platform gave the secret, now the merchant installs it. If that fails, the
        // secret stays on screen to install by hand.
        try {
          await post(`/api/demo-merchant/hooks/${hook}/secrets`, { secret: reg.secret });
          setShownSecret({ endpointId: reg.endpoint.id, secret: reg.secret, note: `installed in the demo merchant's hook "${hook}"` });
        } catch (e) {
          setShownSecret({ endpointId: reg.endpoint.id, secret: reg.secret, note: `not installed in the demo merchant (${e instanceof ApiError ? e.detail : String(e)}): ${kept}` });
          toast("Registered, but the demo merchant didn't take the secret: install it from the Demo merchant screen", "error");
          return;
        }
      }
      toast(`Endpoint registered: ${reg.verification}`, reg.endpoint.status === "ACTIVE" ? "ok" : "info");
    } catch (e) {
      setFormError(e);
    } finally {
      setBusy(false);
    }
  }

  async function act(path: string, message: string) {
    if (!current) return;
    try {
      const result = await post<Registration | Rotation | Endpoint>(`/api/accounts/${account}/endpoints/${current.id}/${path}`);
      if ("secret" in result && result.secret && "previousExpiresAt" in result) {
        setShownSecret({ endpointId: current.id, secret: result.secret, note: `the previous secret keeps signing until ${dateTime(result.previousExpiresAt)}` });
      }
      if ("verification" in result) toast(`Verify: ${result.verification}`, result.endpoint.status === "ACTIVE" ? "ok" : "error");
      else toast(message, "ok");
      setEndpoints(await get<Endpoint[]>(`/api/accounts/${account}/endpoints`));
    } catch (e) {
      toast(e instanceof ApiError ? e.detail : String(e), "error");
    }
  }

  return (
    <div className="grid gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.2fr)]">
      <div className="space-y-4">
        <Section title="Endpoints" testId="endpoints-list">
          <ErrorBanner error={listError} />
          {endpoints && endpoints.length === 0 && <Empty>No endpoints yet. Add one below, or connect the demo merchant.</Empty>}
          {!endpoints && !listError && <Empty>Loading…</Empty>}
          <ul className="divide-y">
            {endpoints?.map((e) => (
              <li key={e.id}>
                <button
                  type="button"
                  data-testid="endpoint-row"
                  data-endpoint-id={e.id}
                  data-status={e.status}
                  data-selected={selected === e.id}
                  onClick={() => setSelected(e.id)}
                  className={`flex w-full flex-col items-start gap-1.5 rounded-md px-2 py-2.5 text-left hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring ${selected === e.id ? "bg-muted" : ""}`}
                >
                  <Mono testId="endpoint-url">{e.url}</Mono>
                  <span className="flex flex-wrap gap-1.5">
                    <EndpointStatusBadge status={e.status} />
                    <HealthBadge health={health[e.id]} />
                  </span>
                </button>
              </li>
            ))}
          </ul>
        </Section>

        <Section title="Add endpoint" testId="endpoint-form">
          <form
            className="space-y-3"
            onSubmit={(ev) => {
              ev.preventDefault();
              register(url, false);
            }}
          >
            <div className="space-y-1.5">
              <Label htmlFor="endpoint-url">URL</Label>
              <Input id="endpoint-url" data-testid="endpoint-url-input" placeholder="https://example.com/webhooks" value={url} onChange={(e) => setUrl(e.target.value)} />
            </div>
            <fieldset className="space-y-1.5">
              <legend className="text-sm font-medium">Event types</legend>
              <div className="flex flex-wrap gap-4">
                {EVENT_TYPES.map((t) => (
                  <label key={t} className="flex items-center gap-1.5 text-sm">
                    <Checkbox
                      data-testid={`event-type-${t}`}
                      checked={types.includes(t)}
                      onCheckedChange={(on) => setTypes((ts) => (on ? [...ts, t] : ts.filter((x) => x !== t)))}
                    />
                    <span className="font-mono text-xs">{t}</span>
                  </label>
                ))}
              </div>
            </fieldset>
            <ErrorBanner error={formError} testId="endpoint-form-error" />
            <div className="flex flex-wrap items-center gap-2">
              <Button type="submit" data-testid="add-endpoint" disabled={busy || !url || types.length === 0}>
                <Plus /> Add endpoint
              </Button>
              {meta?.demoMerchant && (
                <span className="flex items-center gap-2">
                  <span className="text-sm text-muted-foreground">or</span>
                  <Input aria-label="demo merchant hook" data-testid="demo-hook-input" className="w-24" value={hook} onChange={(e) => setHook(e.target.value)} />
                  <Button
                    type="button"
                    variant="outline"
                    data-testid="connect-demo-merchant"
                    disabled={busy || types.length === 0}
                    onClick={async () => {
                      const info = await get<{ hookBaseUrl: string }>("/api/demo-merchant/info");
                      register(`${info.hookBaseUrl}/${hook}`, true);
                    }}
                  >
                    <Plug /> Connect demo merchant
                  </Button>
                </span>
              )}
            </div>
          </form>
        </Section>
      </div>

      <Section title="Details" testId="endpoint-details">
        {!current ? (
          <Empty>Select an endpoint.</Empty>
        ) : (
          <div className="space-y-4">
            <KeyValue
              rows={[
                ["URL", <Mono key="u">{current.url}</Mono>],
                ["Status", <EndpointStatusBadge key="s" status={current.status} />],
                ["Health", <HealthBadge key="h" health={h} />],
                ["Event types", <Mono key="t">{current.eventTypes.join(", ")}</Mono>],
                ["Version", <span key="v" data-testid="endpoint-version">v{current.version}</span>],
                [
                  "delivery-service's copy",
                  <span key="r" data-testid="replica-version" data-lag={lag ?? ""}>
                    {h ? `v${h.replicaVersion} (${lag === 0 ? "current" : `${lag} behind`})` : "none yet"}
                  </span>,
                ],
                ["Endpoint id", <Mono key="i">{current.id}</Mono>],
              ]}
            />
            {current.previousSecretExpiresAt && (
              <p data-testid="rotation-overlap" className="rounded-md bg-info/10 px-3 py-2 text-sm text-info">
                previous secret signs until {dateTime(current.previousSecretExpiresAt)}
              </p>
            )}
            {shownSecret && shownSecret.endpointId === current.id && (
              <div data-testid="secret-once" className="space-y-2 rounded-md border border-warn/40 bg-warn/10 p-3">
                <p className="text-sm font-medium">Signing secret (shown once)</p>
                <div className="flex items-center gap-2">
                  <Mono className="select-all" title="signing secret">
                    <span data-testid="secret-value">{shownSecret.secret}</span>
                  </Mono>
                  <CopyButton value={shownSecret.secret} testId="copy-secret" />
                </div>
                <p className="text-xs text-muted-foreground">{shownSecret.note}</p>
              </div>
            )}
            <div className="flex flex-wrap gap-2">
              {current.status === "PENDING_VERIFICATION" && (
                <Button data-testid="verify-endpoint" variant="outline" onClick={() => act("verify", "verified")}>
                  <ShieldCheck /> Verify
                </Button>
              )}
              <AlertDialog>
                <AlertDialogTrigger asChild>
                  <Button data-testid="rotate-secret" variant="outline" disabled={current.status === "DISABLED"}>
                    <KeyRound /> Rotate secret
                  </Button>
                </AlertDialogTrigger>
                <AlertDialogContent>
                  <AlertDialogHeader>
                    <AlertDialogTitle>Rotate the signing secret?</AlertDialogTitle>
                    <AlertDialogDescription>
                      A new secret signs from now on. The current one keeps signing for 24 hours, so the merchant can deploy the new one without failing deliveries.
                    </AlertDialogDescription>
                  </AlertDialogHeader>
                  <AlertDialogFooter>
                    <AlertDialogCancel>Cancel</AlertDialogCancel>
                    <AlertDialogAction data-testid="rotate-confirm" onClick={() => act("rotate-secret", "secret rotated")}>Rotate</AlertDialogAction>
                  </AlertDialogFooter>
                </AlertDialogContent>
              </AlertDialog>
              <AlertDialog>
                <AlertDialogTrigger asChild>
                  <Button data-testid="disable-endpoint" variant="outline" disabled={current.status === "DISABLED"}>
                    <Ban /> Disable
                  </Button>
                </AlertDialogTrigger>
                <AlertDialogContent>
                  <AlertDialogHeader>
                    <AlertDialogTitle>Disable this endpoint?</AlertDialogTitle>
                    <AlertDialogDescription>No more events are sent to it. Deliveries waiting for it are cancelled when their turn comes.</AlertDialogDescription>
                  </AlertDialogHeader>
                  <AlertDialogFooter>
                    <AlertDialogCancel>Cancel</AlertDialogCancel>
                    <AlertDialogAction data-testid="disable-confirm" onClick={() => act("disable", "endpoint disabled")}>Disable</AlertDialogAction>
                  </AlertDialogFooter>
                </AlertDialogContent>
              </AlertDialog>
              <Button variant="ghost" data-testid="endpoint-deliveries" onClick={() => go("deliveries", { endpointId: current.id })}>
                <RefreshCw /> Its deliveries
              </Button>
            </div>
          </div>
        )}
      </Section>
    </div>
  );
}
