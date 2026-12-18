import { useRef, useState } from "react";
import { Footprints } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { get, post } from "@/app/api";
import { useFacts, usePolling } from "@/app/context";
import { Empty, ErrorBanner, Section, StatusBadge, type Tone } from "@/app/components";
import { go, type Route } from "@/app/hash";
import type { Copies, Run, Told } from "@/app/types";

// The demo visitors: a simulated crowd, outside the shop. What each of them was told, beside what lies in the cache.
// This screen never opens the product's page itself: that would fill the cache.

const TOLD: [Told, string, Tone][] = [
  ["cache", "from the cache", "ok"],
  ["waited", "waited for a rebuild", "info"],
  ["rebuilt", "rebuilt the page", "pending"],
  ["busy", "busy", "warn"],
  ["error", "error", "error"],
];

export function VisitorsScreen({ route }: { route: Route }) {
  const product = route.params.get("product") ?? "1";
  const [scenario, setScenario] = useState<Run["scenario"]>("at-once");
  const [form, setForm] = useState({ visitors: "300", readsPerSecond: "200", share: "100", reviewEverySeconds: "1", seconds: "20" });
  const [run, setRun] = useState<Run | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  async function start() {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError(null);
    setRun(null);
    const stream = scenario === "stream";
    try {
      let current = await post<Run>("/api/demo-visitors/runs", {
        scenario,
        productId: Number(product),
        ...(stream
          ? { readsPerSecond: Number(form.readsPerSecond), share: Number(form.share), reviewEverySeconds: Number(form.reviewEverySeconds), seconds: Number(form.seconds) }
          : { visitors: Number(form.visitors) }),
      });
      setRun(current);
      while (!current.done) {
        await new Promise((r) => setTimeout(r, 400));
        current = await get<Run>(`/api/demo-visitors/runs/${current.id}`, { background: true });
        setRun(current);
      }
    } catch (e) {
      setError(e);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  useFacts(run?.done ? [
    { key: "rebuilds", text: `${run.answered.toLocaleString("en")} answers, ${run.told.rebuilt} rebuilds: every other visitor cost the database nothing` },
    { key: "versions", text: `versions shown: ${Object.entries(run.versions).map(([v, n]) => `${v} (${n}×)`).join(", ") || "none"}` },
    { key: "instances", text: `answered by ${Object.entries(run.instances).map(([i, n]) => `${i} (${n}×)`).join(", ") || "nobody"}` },
  ] : []);

  const field = (id: keyof typeof form, label: string) => (
    <div className="space-y-1.5">
      <Label htmlFor={id}>{label}</Label>
      <Input id={id} data-testid={`visitors-${id}`} className="w-24" inputMode="numeric" value={form[id]} onChange={(e) => setForm({ ...form, [id]: e.target.value })} />
    </div>
  );

  return (
    <div className="space-y-4">
      <p className="rounded-md border border-dashed px-3 py-2 text-sm text-muted-foreground" data-testid="visitors-notice">
        Demo: simulated, outside the shop. These visitors read and review through the same public API as everybody else.
      </p>
      <Section title={<span className="flex items-center gap-1.5"><Footprints className="size-4" /> Send visitors</span>} testId="visitors-form">
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            start();
          }}
        >
          <div className="flex flex-wrap items-end gap-4">
            <div className="space-y-1.5">
              <Label htmlFor="visitors-product">Product number</Label>
              <Input id="visitors-product" data-testid="visitors-product" className="w-28" inputMode="numeric" value={product} onChange={(e) => go("visitors", { product: e.target.value })} />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="visitors-scenario">How they come</Label>
              <select id="visitors-scenario" data-testid="visitors-scenario" className="h-8 rounded-md border bg-background px-2 text-sm" value={scenario} onChange={(e) => setScenario(e.target.value as Run["scenario"])}>
                <option value="at-once">Everybody at once</option>
                <option value="stream">Steady stream</option>
              </select>
            </div>
            {scenario === "at-once" ? field("visitors", "Visitors") : (
              <>
                {field("readsPerSecond", "Reads a second")}
                {field("share", "% on this product")}
                {field("reviewEverySeconds", "A review every (s)")}
                {field("seconds", "For (s)")}
              </>
            )}
            <Button type="submit" data-testid="visitors-run" disabled={busy || !/^\d+$/.test(product)}>{busy ? "Running…" : "Let them in"}</Button>
          </div>
          <p className="text-sm text-muted-foreground">
            {scenario === "at-once" ? "Everybody opens the product's page in the same moment, 300 at most. Product 1 is the trowel with 20,000 reviews."
              : "People keep opening pages, whether or not the ones before have been answered. Those who don't want this product spread over 500 others. 0 seconds between reviews: nobody writes one."}
          </p>
          <ErrorBanner error={error} />
        </form>
      </Section>
      <div className="grid items-start gap-4 lg:grid-cols-2">
        <Section title="What the visitors were told" testId="visitors-told" actions={run && <StatusBadge tone={run.done ? "ok" : "info"} testId="visitors-status">{run.done ? "done" : "running"}</StatusBadge>}>
          {!run ? <Empty>Nobody has come yet.</Empty> : <Tally run={run} />}
        </Section>
        <CopiesOf product={product} />
      </div>
    </div>
  );
}

function Tally({ run }: { run: Run }) {
  const most = Math.max(1, ...Object.values(run.copies));
  return (
    <div className="space-y-4">
      <p className="text-sm tabular-nums"><span data-testid="visitors-answered">{run.answered}</span> of {run.reads} answered</p>
      <ul className="grid grid-cols-2 gap-2 sm:grid-cols-3">
        {TOLD.map(([key, word, tone]) => (
          <li key={key} className="rounded-md border p-2">
            <div className="font-mono text-2xl tabular-nums" data-testid={`told-${key}`}>{run.told[key]}</div>
            <StatusBadge tone={tone}>{word}</StatusBadge>
          </li>
        ))}
        <li className="rounded-md border p-2">
          <div className="font-mono text-2xl tabular-nums"><span data-testid="reviews-confirmed">{run.reviewsConfirmed}</span><span className="text-sm text-muted-foreground"> of {run.reviews}</span></div>
          <StatusBadge tone="info">reviews confirmed</StatusBadge>
        </li>
      </ul>
      <p className="flex items-center gap-2 text-sm">
        answers older than a confirmed review:
        <span className="font-mono text-lg" data-testid="older">{run.olderThanConfirmed}</span>
        <StatusBadge tone={run.olderThanConfirmed === 0 ? "ok" : "error"}>{run.olderThanConfirmed === 0 ? "none" : "stale"}</StatusBadge>
      </p>
      <div>
        <h3 className="mb-1.5 text-xs font-semibold text-muted-foreground">Pages from the cache, by copy</h3>
        <ul className="space-y-1">
          {[1, 2, 3, 4, 5, 6, 7, 8].map((copy) => (
            <li key={copy} className="grid grid-cols-[3.5rem_1fr_3rem] items-center gap-2 text-xs tabular-nums">
              <span className="text-muted-foreground">copy {copy}</span>
              <span className="h-3 rounded-sm bg-muted"><span className="block h-3 rounded-sm bg-primary" style={{ width: `${((run.copies[copy] ?? 0) / most) * 100}%` }} /></span>
              <span className="text-right font-mono">{run.copies[copy] ?? 0}</span>
            </li>
          ))}
        </ul>
      </div>
      {Object.keys(run.errors).length > 0 && (
        <ul className="list-disc pl-5 text-sm text-error" data-testid="visitors-errors">{Object.entries(run.errors).map(([what, n]) => <li key={what}>{n} × {what}</li>)}</ul>
      )}
    </div>
  );
}

function CopiesOf({ product }: { product: string }) {
  const [copies, setCopies] = useState<Copies | null>(null);
  const [error, setError] = useState<unknown>(null);
  usePolling(async () => {
    if (!/^\d+$/.test(product)) return;
    try {
      setCopies(await get<Copies>(`/api/products/${product}/copies`, { background: true }));
      setError(null);
    } catch (e) {
      setError(e);
    }
  }, 1000, [product]);
  return (
    <Section title={`Product ${product} in the cache`} testId="copies">
      <ErrorBanner error={error} />
      {copies?.redisAway && <Empty>Redis is away.</Empty>}
      {copies && !copies.redisAway && (
        <table className="w-full text-sm tabular-nums">
          <thead className="text-left text-xs text-muted-foreground">
            <tr><th className="py-1 font-normal">copy</th><th className="py-1 font-normal">holds</th><th className="py-1 font-normal">version</th><th className="py-1 font-normal">built by</th><th className="py-1 text-right font-normal">seconds left</th></tr>
          </thead>
          <tbody>
            {copies.copies.map((c) => (
              <tr key={c.copy} className="border-t" data-testid="copy" data-holds={c.holds} data-version={c.version}>
                <td className="py-1.5 font-mono">{c.copy}</td>
                <td className="py-1.5"><StatusBadge tone={c.holds === "page" ? "ok" : c.holds === "mark" ? "warn" : "pending"}>{c.holds}</StatusBadge></td>
                <td className="py-1.5 font-mono">{c.version || "–"}</td>
                <td className="py-1.5 font-mono text-xs">{c.builtBy ?? "–"}</td>
                <td className="py-1.5 text-right font-mono">{c.holds === "nothing" ? "–" : c.secondsLeft}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </Section>
  );
}
