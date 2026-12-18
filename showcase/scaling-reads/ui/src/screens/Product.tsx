import { useEffect, useRef, useState } from "react";
import { Star } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { ApiError, get, put, type Fact } from "@/app/api";
import { useApp, useFacts, usePolling } from "@/app/context";
import { Empty, ErrorBanner, Rating, Section } from "@/app/components";
import { dateTime, money } from "@/app/format";
import { cn } from "@/lib/utils";
import type { Product, ProductPage, Review, ReviewSaved } from "@/app/types";

// One product. Asked again every 2 s while somebody looks at it. The page only ever moves forward: copies change one
// after the other, so an answer may be a version older than the one before, and such an answer is not shown.

export function ProductScreen({ id }: { id: string }) {
  if (!/^\d{1,18}$/.test(id)) return <ErrorBanner error="there is no such product: the address should end with a number" />;
  return <OneProduct id={id} />;
}

function OneProduct({ id }: { id: string }) {
  const { meta, shopper } = useApp();
  const [page, setPage] = useState<ProductPage | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [facts, setFacts] = useState<Fact[]>([]);
  const saidUntil = useRef(0); // what a save was told stays readable for a while
  const [older, setOlder] = useState<Review[]>([]);
  const [more, setMore] = useState(true);
  const before = useRef<ProductPage | null>(null);
  const listing = useRef(0); // goes up when the older reviews are asked for from the start again
  const [fresh, setFresh] = useState<{ price: boolean; reviews: Set<string> }>({ price: false, reviews: new Set() });

  async function load(background: boolean) {
    try {
      const answer = await get<Product>(`/api/products/${id}`, { background });
      const now = answer.product;
      const was = before.current;
      if (!was || now.version > was.version) {
        if (was) {
          const known = new Map(was.newest.map((r) => [r.id, r.editedAt]));
          setFresh({
            price: now.price !== was.price,
            reviews: new Set(now.newest.filter((r) => !known.has(r.id) || known.get(r.id) !== r.editedAt).map(key)),
          });
          // With older reviews open, what drops out of the newest moves there. If more came in than the page shows, there
          // is a gap between the two: then the older ones are asked for again.
          if (now.newest.some((r) => known.has(r.id))) setOlder((o) => (o.length ? merged(was.newest, o) : o));
          else {
            listing.current++;
            setOlder([]);
            setMore(true);
          }
        }
        before.current = now;
        setPage(now);
      }
      if (Date.now() > saidUntil.current) setFacts(answer.facts);
      setError(null);
    } catch (e) {
      setError(e); // the page keeps what it shows
    }
  }
  const first = useRef(true);
  usePolling(() => {
    const background = !first.current;
    first.current = false;
    return load(background);
  }, 2000, [id]);
  useFacts(facts);

  function saved(result: ReviewSaved) {
    saidUntil.current = Date.now() + 10_000;
    setFacts(result.facts);
    setOlder((o) => o.map((r) => (r.id === result.review.id ? result.review : r)));
    load(false);
  }

  const shown = merged(page?.newest ?? [], older);

  const olderInFlight = useRef(false);
  async function showOlder() {
    const last = shown[shown.length - 1];
    if (!last || olderInFlight.current) return; // a double click must not ask twice
    olderInFlight.current = true;
    const asked = listing.current;
    try {
      const answer = await get<{ reviews: Review[]; more: boolean }>(`/api/products/${id}/reviews?before=${last.id}`);
      if (asked !== listing.current) return; // it continues a list that isn't shown any more
      setOlder((o) => merged(o, answer.reviews));
      setMore(answer.more);
    } catch (e) {
      setError(e);
    } finally {
      olderInFlight.current = false;
    }
  }

  if (!page) return error ? <ErrorBanner error={error} /> : <Empty>Loading…</Empty>;
  return (
    <div className="space-y-4">
      <ErrorBanner error={error} />
      <div className="grid items-start gap-4 grid-cols-1 lg:grid-cols-[minmax(0,1fr)_22rem]">
        <div className="space-y-4">
          <section className="rounded-lg border bg-card p-5">
            <div className="flex flex-wrap items-baseline justify-between gap-x-6 gap-y-1">
              <h1 className="min-w-0 text-xl font-semibold wrap-anywhere" data-testid="product-title">{page.name}</h1>
              <span key={page.price} className={cn("rounded px-1 font-mono text-xl tabular-nums", fresh.price && "flash")} data-testid="price">{money(page.price)}</span>
            </div>
            <p className="mt-1 flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
              <Rating rating={page.rating} reviews={page.reviews} testId="rating" />
              <span>{page.category}</span>
              <span className="min-w-0 font-mono text-xs wrap-anywhere">{page.sku}</span>
              <span className="text-xs" data-testid="version" data-version={page.version}>version {page.version}</span>
            </p>
            <p className="mt-4 text-sm leading-relaxed wrap-anywhere whitespace-pre-line" data-testid="description">{page.description}</p>
            {meta?.demoVisitors && (
              <a className="mt-4 inline-block text-sm text-primary hover:underline" href={`#/visitors?product=${page.id}`}>Send visitors here…</a>
            )}
          </section>
          <Section title="Reviews" testId="reviews">
            {shown.length === 0 && <Empty>Nobody has reviewed this yet.</Empty>}
            <ul className="divide-y">
              {shown.map((r) => (
                <li key={key(r)} data-testid="review" data-shopper={r.shopper} className={cn("rounded-md px-2 py-3", fresh.reviews.has(key(r)) && "flash")}>
                  <div className="flex flex-wrap items-center gap-x-3 text-sm">
                    <Stars rating={r.rating} />
                    <span className="min-w-0 font-medium wrap-anywhere">{r.shopper}</span>
                    <span className="text-xs text-muted-foreground">{dateTime(r.createdAt)}{r.editedAt && ", changed"}</span>
                  </div>
                  {r.comment && <p className="mt-1 text-sm wrap-anywhere whitespace-pre-line" data-testid="review-comment">{r.comment}</p>}
                </li>
              ))}
            </ul>
            {more && page.reviews > shown.length && (
              <div className="pt-3 text-center">
                <Button variant="outline" size="sm" data-testid="older-reviews" onClick={showOlder}>Older reviews</Button>
              </div>
            )}
          </Section>
        </div>
        <YourReview product={page.id} shopper={shopper} onSaved={saved} />
      </div>
    </div>
  );
}

/** Newest first, each once; where both have a review, the first list's. */
const merged = (first: Review[], second: Review[]) =>
  [...first, ...second.filter((r) => !first.some((f) => f.id === r.id))].sort((a, b) => b.id - a.id);

const key = (r: Review) => `${r.id}-${r.editedAt ?? ""}`;

function Stars({ rating }: { rating: number }) {
  return (
    <span className="inline-flex" role="img" aria-label={`${rating} of 5 stars`}>
      {[1, 2, 3, 4, 5].map((n) => <Star key={n} className={cn("size-3.5", n <= rating ? "fill-current text-warn" : "text-muted-foreground/50")} aria-hidden />)}
    </span>
  );
}

/** One review per shopper, written or changed here. */
function YourReview({ product, shopper, onSaved }: { product: number; shopper: string; onSaved: (r: ReviewSaved) => void }) {
  const { toast } = useApp();
  const [rating, setRating] = useState(0);
  const [comment, setComment] = useState("");
  const [had, setHad] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [said, setSaid] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  useEffect(() => {
    let gone = false;
    get<Review>(`/api/products/${product}/reviews/${shopper}`, { background: true })
      .then((mine) => {
        if (gone) return;
        setRating(mine.rating);
        setComment(mine.comment);
        setHad(true);
      })
      .catch((e) => !gone && !(e instanceof ApiError && e.status === 404) && setError(e));
    return () => {
      gone = true;
    };
  }, [product, shopper]);

  async function save() {
    if (inFlight.current) return; // a double click must not send two
    inFlight.current = true;
    setBusy(true);
    setSaid(null);
    try {
      const result = await put<ReviewSaved>(`/api/products/${product}/reviews/${shopper}`, { rating, comment });
      setHad(true);
      setError(null);
      setSaid(result.showsEverywhere ? "It is in. Everybody sees it now." : "It is in, and may take a few seconds to show everywhere.");
      toast("Thank you for your review", "ok");
      onSaved(result);
    } catch (e) {
      setError(e);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <Section title={had ? `Your review, ${shopper}` : `What do you think, ${shopper}?`} testId="your-review">
      <form
        className="space-y-3"
        onSubmit={(e) => {
          e.preventDefault();
          save();
        }}
      >
        <fieldset className="flex gap-1">
          <legend className="sr-only">Stars</legend>
          {[1, 2, 3, 4, 5].map((n) => (
            <label key={n} className="cursor-pointer rounded-md p-1 hover:bg-muted has-focus-visible:outline-2 has-focus-visible:outline-ring">
              <input type="radio" name="rating" value={n} className="sr-only" data-testid={`stars-${n}`} checked={rating === n} onChange={() => setRating(n)} />
              <Star className={cn("size-6", n <= rating ? "fill-current text-warn" : "text-muted-foreground")} aria-hidden />
              <span className="sr-only">{n} {n === 1 ? "star" : "stars"}</span>
            </label>
          ))}
        </fieldset>
        <div className="space-y-1.5">
          <Label htmlFor="comment">In your own words</Label>
          <Textarea id="comment" data-testid="comment" rows={4} maxLength={1000} value={comment} onChange={(e) => setComment(e.target.value)} />
        </div>
        <ErrorBanner error={error} testId="review-error" />
        {said && <p role="status" data-testid="review-said" className="rounded-md border border-ok/40 bg-ok/10 px-3 py-2 text-sm text-ok">{said}</p>}
        <Button type="submit" className="w-full" data-testid="send-review" disabled={busy || rating === 0}>{busy ? "Sending…" : had ? "Change your review" : "Send your review"}</Button>
      </form>
    </Section>
  );
}
