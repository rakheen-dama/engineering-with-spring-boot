import { useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import { get, type Fact } from "@/app/api";
import { useFacts } from "@/app/context";
import { Empty, ErrorBanner, Rating, Section } from "@/app/components";
import { money } from "@/app/format";
import { go, type Route } from "@/app/hash";
import { cn } from "@/lib/utils";
import type { Category, ListRow, Products } from "@/app/types";

// A category's products, best rated or cheapest first. Read from the database as they lie in the index.

export function CatalogueScreen({ route }: { route: Route }) {
  const category = route.params.get("category") ?? "hand-tools";
  const order = route.params.get("order") ?? "rating";
  const [categories, setCategories] = useState<Category[]>([]);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    get<Category[]>("/api/categories", { background: true }).then(setCategories).catch(setError);
  }, []);

  return (
    <div className="space-y-4">
      <ErrorBanner error={error} />
      <div className="flex flex-wrap items-center justify-between gap-3">
        <nav className="flex flex-wrap gap-1" aria-label="categories">
          {categories.map((c) => (
            <a
              key={c.slug}
              href={`#/catalogue?category=${c.slug}&order=${order}`}
              data-testid={`category-${c.slug}`}
              aria-current={c.slug === category ? "page" : undefined}
              className={cn(
                "rounded-full border px-3 py-1 text-sm focus-visible:outline-2 focus-visible:outline-ring",
                c.slug === category ? "border-primary bg-primary/10 font-medium text-primary" : "hover:bg-muted",
              )}
            >
              {c.name}
            </a>
          ))}
        </nav>
        <label className="flex items-center gap-2 text-sm">
          <span className="text-muted-foreground">Order by</span>
          <select data-testid="order" className="h-8 rounded-md border bg-background px-2 text-sm" value={order} onChange={(e) => go("catalogue", { category, order: e.target.value })}>
            <option value="rating">best rated</option>
            <option value="price">cheapest</option>
          </select>
        </label>
      </div>
      <List key={`${category}-${order}`} title={categories.find((c) => c.slug === category)?.name ?? category} query={`category=${encodeURIComponent(category)}&order=${order}`} />
    </div>
  );
}

function List({ title, query }: { title: string; query: string }) {
  const [rows, setRows] = useState<ListRow[] | null>(null);
  const [next, setNext] = useState<string | null>(null);
  const [facts, setFacts] = useState<Fact[]>([]);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  async function load(after: string | null) {
    setBusy(true);
    try {
      const page = await get<Products>(`/api/products?${query}${after ? `&after=${after}` : ""}`);
      setRows((seen) => (after ? [...(seen ?? []), ...page.products] : page.products));
      setNext(page.next);
      setFacts(page.facts);
      setError(null);
    } catch (e) {
      setError(e); // and keep what is there
    } finally {
      setBusy(false);
    }
  }
  useEffect(() => {
    load(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  useFacts(facts);

  return (
    <Section title={title} testId="products">
      <ErrorBanner error={error} />
      {rows === null && !error && <Empty>Loading…</Empty>}
      {rows?.length === 0 && <Empty>Nothing here yet.</Empty>}
      <ul className="grid grid-cols-1 gap-x-6 sm:grid-cols-2 lg:grid-cols-3">
        {rows?.map((p) => (
          <li key={p.id} className="border-b">
            <a
              href={`#/product?id=${p.id}`}
              data-testid="product-row"
              data-product-id={p.id}
              className="flex h-full items-start justify-between gap-3 rounded-md px-2 py-3 hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring"
            >
              <span className="min-w-0">
                <span className="block font-medium wrap-anywhere" data-testid="product-name">{p.name}</span>
                <Rating rating={p.rating} reviews={p.reviews} testId="product-rating" />
              </span>
              <span className="font-mono text-sm tabular-nums" data-testid="product-price">{money(p.price)}</span>
            </a>
          </li>
        ))}
      </ul>
      {next && (
        <div className="pt-4 text-center">
          <Button variant="outline" data-testid="show-more" disabled={busy} onClick={() => load(next)}>{busy ? "Loading…" : "Show more"}</Button>
        </div>
      )}
    </Section>
  );
}
