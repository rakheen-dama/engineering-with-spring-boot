import { useEffect, useRef, useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { ApiError, get, post, put, type Fact } from "@/app/api";
import { useApp, useFacts } from "@/app/context";
import { ErrorBanner, Section } from "@/app/components";
import { money } from "@/app/format";
import type { Category, ListRow, PriceChanged } from "@/app/types";

// The shopkeeper's side: add a product, change a price. There are no accounts, so anybody can (README, known limits).

/** Anything that isn't a number goes to the server as typed, which says what is wrong with it. */
const number = (raw: string) => (raw.trim() === "" ? null : /^-?(\d+\.?\d*|\.\d+)$/.test(raw.trim()) ? Number(raw) : raw);

export function StockRoomScreen() {
  const [facts, setFacts] = useState<Fact[]>([]);
  useFacts(facts);
  return (
    <div className="grid items-start gap-4 grid-cols-1 lg:grid-cols-[minmax(0,1fr)_22rem]">
      <AddProduct onFacts={setFacts} />
      <ChangePrice onFacts={setFacts} />
    </div>
  );
}

function AddProduct({ onFacts }: { onFacts: (f: Fact[]) => void }) {
  const { toast } = useApp();
  const empty = { name: "", sku: "", price: "", description: "" };
  const [form, setForm] = useState(empty);
  const [category, setCategory] = useState("hand-tools");
  const [categories, setCategories] = useState<Category[]>([]);
  const [added, setAdded] = useState<ListRow | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  useEffect(() => {
    get<Category[]>("/api/categories", { background: true }).then(setCategories).catch(setError);
  }, []);

  async function add() {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setAdded(null);
    try {
      const result = await post<{ product: ListRow; facts: Fact[] }>("/api/products", { ...form, price: number(form.price), category });
      setAdded(result.product);
      onFacts(result.facts);
      setForm(empty);
      setError(null);
      toast(`${result.product.name} is in the catalogue`, "ok");
    } catch (e) {
      setError(e);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  const text = (key: keyof typeof form) => ({
    id: `new-${key}`,
    "data-testid": `new-${key}`,
    value: form[key],
    "aria-invalid": !!problem(error, key),
    "aria-describedby": `new-${key}-hint`,
    onChange: (e: { target: { value: string } }) => setForm({ ...form, [key]: e.target.value }),
  });

  return (
    <Section title="Add a product" testId="add-product">
      <form
        className="space-y-4"
        onSubmit={(e) => {
          e.preventDefault();
          add();
        }}
      >
        <div className="flex flex-wrap gap-4">
          <Field id="new-name" label="Name" hint="up to 200 characters" error={problem(error, "name")}><Input className="w-72 max-w-full" {...text("name")} /></Field>
          <Field id="new-sku" label="SKU" hint="its own, e.g. HT-2001" error={problem(error, "sku")}><Input className="w-36" {...text("sku")} /></Field>
          <Field id="new-price" label="Price in £" hint="0.01 to 99,999.99" error={problem(error, "price")}><Input className="w-28" inputMode="decimal" {...text("price")} /></Field>
          <Field id="new-category" label="Category" hint="">
            <select id="new-category" data-testid="new-category" className="h-8 rounded-md border bg-background px-2 text-sm" value={category} onChange={(e) => setCategory(e.target.value)}>
              {categories.map((c) => <option key={c.slug} value={c.slug}>{c.name}</option>)}
            </select>
          </Field>
        </div>
        <Field id="new-description" label="Description" hint="up to 2,000 characters" error={problem(error, "description")}><Textarea rows={3} {...text("description")} /></Field>
        <ErrorBanner error={error} testId="add-error" />
        <div className="flex items-center gap-4">
          <Button type="submit" data-testid="add" disabled={busy}>{busy ? "Adding…" : "Add it"}</Button>
          {added && (
            <a className="text-sm text-primary hover:underline" data-testid="added" data-product-id={added.id} href={`#/product?id=${added.id}`}>
              {added.name}, product {added.id}: open its page
            </a>
          )}
        </div>
      </form>
    </Section>
  );
}

function ChangePrice({ onFacts }: { onFacts: (f: Fact[]) => void }) {
  const [product, setProduct] = useState("1");
  const [price, setPrice] = useState("");
  const [changed, setChanged] = useState<PriceChanged | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  async function change() {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setChanged(null);
    try {
      const result = await put<PriceChanged>(`/api/products/${encodeURIComponent(product.trim())}/price`, { price: number(price) });
      setChanged(result);
      onFacts(result.facts);
      setError(null);
    } catch (e) {
      setError(e);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <Section title="Change a price" testId="change-price">
      <form
        className="space-y-4"
        onSubmit={(e) => {
          e.preventDefault();
          change();
        }}
      >
        <div className="flex gap-4">
          <Field id="price-product" label="Product number" hint="it is in the page's address"><Input id="price-product" data-testid="price-product" className="w-32" inputMode="numeric" value={product} onChange={(e) => setProduct(e.target.value)} /></Field>
          <Field id="price-new" label="New price in £" hint="" error={problem(error, "price")}><Input id="price-new" data-testid="price-new" className="w-28" inputMode="decimal" value={price} aria-invalid={!!problem(error, "price")} onChange={(e) => setPrice(e.target.value)} /></Field>
        </div>
        <ErrorBanner error={error} testId="price-error" />
        {changed && (
          <p role="status" data-testid="price-said" className="rounded-md border border-ok/40 bg-ok/10 px-3 py-2 text-sm text-ok">
            Product {changed.id} costs {money(changed.price)} now.{changed.showsEverywhere ? "" : " It may take a few seconds to show everywhere."}
          </p>
        )}
        <Button type="submit" data-testid="change" disabled={busy || !product.trim()}>{busy ? "Changing…" : "Change it"}</Button>
      </form>
    </Section>
  );
}

const problem = (error: unknown, field: string) =>
  error instanceof ApiError ? error.problem.errors?.find((e) => e.field === field)?.message : undefined;

function Field({ id, label, hint, error, children }: { id: string; label: string; hint: string; error?: string; children: ReactNode }) {
  return (
    <div className="space-y-1.5">
      <Label htmlFor={id}>{label}</Label>
      {children}
      <p id={`${id}-hint`} className={`max-w-72 text-xs ${error ? "text-error" : "text-muted-foreground"}`}>{error ?? hint}</p>
    </div>
  );
}
