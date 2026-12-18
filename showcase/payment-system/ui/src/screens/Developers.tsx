import { useState } from "react";
import { Plus, Trash2 } from "lucide-react";
import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription, AlertDialogFooter, AlertDialogHeader,
  AlertDialogTitle, AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { del, post } from "@/app/api";
import { CopyButton, Empty, ErrorBanner, KeyValue, Mono, Refresh, Section } from "@/app/components";
import { useAction, useApp, useData, type Loaded } from "@/app/context";
import { dateTime } from "@/app/format";
import type { Route } from "@/app/hash";
import { signingExample } from "@/app/signingExample";
import type { CreatedWebhookEndpoint, Developers, WebhookEndpoint } from "@/app/types";
import { DeliveryLog } from "@/screens/Deliveries";

// What a merchant's developers need: the publishable key, how to sign a request, where webhooks go, and what was sent.

export function DevelopersScreen({ route }: { route: Route }) {
  const keys = useData<Developers>("/api/developers");
  const endpoints = useData<{ items: WebhookEndpoint[] }>("/api/webhook-endpoints");
  return (
    <div className="space-y-4">
      <h1 className="sr-only">Developers</h1>
      <div className="grid items-start gap-4 lg:grid-cols-2">
        <Section title="Keys" testId="keys">
          <ErrorBanner error={keys.error} testId="keys-error" />
          {!keys.data && !keys.error && <Empty>Loading…</Empty>}
          {keys.data && (
            <div className="space-y-4">
              <KeyValue
                rows={[
                  ["Publishable key", <span key="k" className="flex flex-wrap items-center gap-2"><Mono testId="publishable-key">{keys.data.publishableKey}</Mono><CopyButton value={keys.data.publishableKey} testId="copy-publishable-key" /></span>],
                  ["Merchant", <span key="m">{keys.data.name} <Mono>{keys.data.merchantId}</Mono></span>],
                ]}
              />
              <p className="text-sm text-muted-foreground">
                The publishable key names you and may be seen in a browser. Your secret key signs requests; it was shown once, when you joined, and can't be shown again.
              </p>
              <SigningExample publishableKey={keys.data.publishableKey} />
            </div>
          )}
        </Section>
        <Endpoints endpoints={endpoints} />
      </div>
      <DeliveryLog route={route} endpoints={endpoints.data?.items ?? []} />
    </div>
  );
}

function SigningExample({ publishableKey }: { publishableKey: string }) {
  const code = signingExample(publishableKey, window.location.origin);
  return (
    <div className="rounded-md border bg-muted/50">
      <div className="flex items-center justify-between px-3 py-1.5">
        <h3 className="text-xs text-muted-foreground">Sign a request (Node)</h3>
        <CopyButton value={code} testId="copy-signing-example" />
      </div>
      <pre data-testid="signing-example" tabIndex={0} aria-label="signing example" className="max-h-96 overflow-auto px-3 pb-3 font-mono text-xs leading-relaxed">{code}</pre>
    </div>
  );
}

function Endpoints({ endpoints }: { endpoints: Loaded<{ items: WebhookEndpoint[] }> }) {
  const { toast } = useApp();
  const [address, setAddress] = useState("");
  const [created, setCreated] = useState<CreatedWebhookEndpoint | null>(null);
  const add = useAction();
  const remove = useAction();

  return (
    <Section title="Webhook endpoints" testId="webhook-endpoints" actions={<Refresh list={endpoints} testId="endpoints-refresh" />}>
      <div className="space-y-4">
        <ErrorBanner error={endpoints.error} testId="endpoints-error" />
        {!endpoints.data && !endpoints.error && <Empty>Loading…</Empty>}
        {endpoints.data?.items.length === 0 && <Empty>No endpoints yet. Add the address that should hear about your payments.</Empty>}
        <ul className="divide-y">
          {endpoints.data?.items.map((e) => (
            <li key={e.id} data-testid="endpoint-row" data-endpoint-id={e.id} className="flex items-center justify-between gap-3 py-2">
              <span className="min-w-0">
                <Mono testId="endpoint-url" className="block">{e.url}</Mono>
                <span className="text-xs text-muted-foreground"><span className="font-mono">{e.id}</span>, since {dateTime(e.createdAt)}</span>
              </span>
              <AlertDialog>
                <AlertDialogTrigger asChild>
                  <Button size="icon-sm" variant="ghost" aria-label={`delete ${e.url}`} data-testid="delete-endpoint" disabled={remove.busy}><Trash2 /></Button>
                </AlertDialogTrigger>
                <AlertDialogContent>
                  <AlertDialogHeader>
                    <AlertDialogTitle>Delete this endpoint?</AlertDialogTitle>
                    <AlertDialogDescription className="break-all">Nothing more is sent to {e.url}. Deliveries that still wait for it end as failed; the log keeps them.</AlertDialogDescription>
                  </AlertDialogHeader>
                  <AlertDialogFooter>
                    <AlertDialogCancel>Keep it</AlertDialogCancel>
                    <AlertDialogAction
                      data-testid="delete-endpoint-confirm"
                      onClick={() =>
                        remove.run(async () => {
                          try {
                            await del(`/api/webhook-endpoints/${e.id}`);
                            if (created?.id === e.id) setCreated(null);
                            toast("Endpoint deleted", "ok");
                          } finally {
                            endpoints.reload();
                          }
                        })
                      }
                    >
                      Delete
                    </AlertDialogAction>
                  </AlertDialogFooter>
                </AlertDialogContent>
              </AlertDialog>
            </li>
          ))}
        </ul>
        <ErrorBanner error={remove.error} testId="delete-endpoint-error" />
        {created && (
          <div data-testid="secret-once" role="status" className="space-y-2 rounded-md border border-warn/50 bg-warn/10 p-3 text-sm">
            <p className="font-medium">The signing secret of {created.url}: shown only now</p>
            <div className="flex flex-wrap items-center gap-2"><Mono testId="secret-value" className="select-all">{created.secret}</Mono><CopyButton value={created.secret} testId="copy-secret" /></div>
            <p>Store it on your server: it proves that a webhook came from us. If you lose it, delete the endpoint and add it again.</p>
            <Button size="sm" variant="outline" data-testid="secret-stored" onClick={() => setCreated(null)}>I have stored it</Button>
          </div>
        )}
        <form
          className="space-y-2"
          onSubmit={(ev) => {
            ev.preventDefault();
            add.run(async () => {
              const endpoint = await post<CreatedWebhookEndpoint>("/api/webhook-endpoints", { url: address.trim() });
              setCreated(endpoint); // the only time the secret is there: before anything else can go wrong
              setAddress("");
              endpoints.reload();
            });
          }}
        >
          <Label htmlFor="endpoint-address">Add an endpoint</Label>
          <div className="flex gap-2">
            <Input id="endpoint-address" data-testid="endpoint-address" type="url" required maxLength={2048} placeholder="https://shop.example/webhooks" value={address} onChange={(e) => setAddress(e.target.value)} />
            <Button type="submit" data-testid="add-endpoint" disabled={add.busy}><Plus /> {add.busy ? "Adding…" : "Add"}</Button>
          </div>
          <ErrorBanner error={add.error} testId="add-endpoint-error" />
        </form>
      </div>
    </Section>
  );
}
