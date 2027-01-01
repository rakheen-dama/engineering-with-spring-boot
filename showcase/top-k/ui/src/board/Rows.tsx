import { memo, useLayoutEffect, useRef, useState } from "react";
import { cn } from "@/lib/utils";
import { byline, clothOf, Link, nameOf, Spine } from "../app/components";
import { boardAt } from "../logic/address";
import { number } from "../logic/freshness";
import { arrange, shelf, wallShelf, type Place, type Placed } from "../logic/rows";
import { initials } from "../logic/spine";
import type { Row, Window } from "../logic/types";

const GLIDE_MS = 250;
const TINT_MS = 900;

/**
 * The titles, each in its place. Places are fixed and a row is moved there by `translate` alone, so nothing around it is laid
 * out again. A row is the same element for as long as its title is listed; when the order changes, it glides.
 */
export function Rows({ titles, window: shown, open, wall = false, dimmed }: { titles: Row[]; window: Window; open: string | null; wall?: boolean; dimmed: boolean }) {
  const list = useRef<HTMLOListElement>(null);
  const [size, setSize] = useState<{ w: number; h: number; rem: number } | null>(null);
  useLayoutEffect(() => {
    const measure = () => {
      const { clientWidth: w, clientHeight: h } = list.current!.parentElement!;
      const rem = parseFloat(getComputedStyle(document.documentElement).fontSize);
      setSize((s) => (s && s.w === w && (s.h === h || !wall) && s.rem === rem ? s : { w, h, rem }));
    };
    measure();
    const watcher = new ResizeObserver(measure);
    watcher.observe(list.current!.parentElement!);
    return () => watcher.disconnect();
  }, [wall]);

  // Whoever points at a row, or has reached it with the keyboard, finds it where it was.
  const [pointed, setPointed] = useState(false);
  const [focused, setFocused] = useState(false);
  const held = !wall && (pointed || focused);
  const last = useRef<Placed[]>([]);
  const places = size && (wall ? wallShelf(size.w, size.h) : shelf(size.w, size.rem));
  const placed = arrange(last.current, places ? titles.slice(0, places.room) : [], held);

  const drawn = useRef(new Map<string, { x: number; y: number; loans: number | null }>());
  const drawnFor = useRef<typeof size>(null);
  useLayoutEffect(() => {
    last.current = placed;
    if (!places) return;
    const before = drawn.current;
    drawn.current = new Map(placed.map((p) => [p.titleId, { ...places.at(p.slot), loans: p.loans }]));
    const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (calm || drawnFor.current !== size) return void (drawnFor.current = size);
    const top = list.current!.getBoundingClientRect().top;
    const seen = ({ y }: { y: number }) => top + y > -100 && top + y < window.innerHeight; // a phone shows a tenth of them
    for (const row of list.current!.children as Iterable<HTMLElement>) {
      const id = row.dataset.title!;
      const [was, is] = [before.get(id), drawn.current.get(id)];
      if (!was || !is || !(seen(was) || seen(is))) continue;
      if (was.x !== is.x || was.y !== is.y) {
        const layer = is.y < was.y || is.x < was.x ? 2 : 1; // who climbs passes in front
        row.animate([{ translate: `${was.x}px ${was.y}px`, zIndex: layer }, { translate: `${is.x}px ${is.y}px`, zIndex: layer }], { duration: GLIDE_MS, easing: "cubic-bezier(.3,.7,.3,1)" });
      }
      if (was.loans !== is.loans) row.querySelector("[data-tint]")?.animate([{ opacity: 1 }, { opacity: 0 }], { duration: TINT_MS, easing: "ease-in" });
    }
  });

  return (
    <>
      <p aria-hidden className={cn("mb-1.5 h-5 text-sm text-muted-foreground", wall && "hidden")}>{held ? "The rows hold still while you are on them. The figures go on." : ""}</p>
      <div className={cn("relative", wall && "min-h-0 flex-1")}>
        <ol ref={list} data-held={held || undefined} aria-label="Most lent titles, the first one first" className={cn("rows relative", dimmed && "dimmed")} style={{ height: places ? places.height(placed.length) : 0, ...room(titles[0]?.loans ?? 0) }}
          onPointerEnter={() => setPointed(true)} onPointerLeave={() => setPointed(false)}
          onFocus={(e) => setFocused(e.target.matches(":focus-visible"))} onBlur={(e) => !e.currentTarget.contains(e.relatedTarget) && setFocused(false)}>
          {places && placed.map((p) => {
            const { x, y, w, h, font, big, two } = places.at(p.slot);
            return <Line key={p.titleId} titleId={p.titleId} title={p.title} author={p.author} rank={p.rank} loans={p.loans} x={x} y={y} w={w} h={h} font={font} big={big} two={two} to={wall ? null : boardAt({ window: shown, title: p.titleId })} open={open === p.titleId} />;
          })}
        </ol>
      </div>
    </>
  );
}

/** The column is as wide as 99,999 needs; wider for all rows alike once the first title has passed that. */
const room = (most: number) => (most < 100_000 ? {} : { "--loans": `${(number(most).length * 0.75 + 0.6).toFixed(2)}em` });

type LineProps = Omit<Placed, "slot"> & Place & { to: string | null; open: boolean };

const Line = memo(function Line({ x, y, w, h, font, big, two, to, open, ...title }: LineProps) {
  const { titleId, rank, loans } = title;
  const figures = (
    <>
      <Figure className="rank">{rank === null ? "–" : String(rank)}</Figure>
      {big ? (
        <span className="book" style={{ background: clothOf(titleId, title.title) }}>
          <span aria-hidden className="label">{initials(titleId, title.title)}</span>
          <span className="lettering"><span className="name">{nameOf(title)}</span><span className="author">{byline(title)}</span></span>
        </span>
      ) : (
        <>
          <Spine titleId={titleId} title={title.title} />
          <span className="lettering"><span className="name">{nameOf(title)}</span><span className="author">{byline(title)}</span></span>
        </>
      )}
      <Figure className="loans" unit={loans === null ? "" : loans === 1 ? " loan" : " loans"}>{loans === null ? "off the list" : number(loans)}</Figure>
    </>
  );
  // A row that comes into places of another size is written anew inside; the row itself stays.
  const sort = `${big} ${w}`;
  const inside = cn("line", big ? "big" : "small", two && "two", loans === null && "gone");
  return (
    <li data-testid={`row-${titleId}`} data-title={titleId} data-rank={rank ?? ""} data-loans={loans ?? ""} style={{ translate: `${x}px ${y}px`, width: w, height: h, fontSize: font }}>
      {to === null ? <div key={sort} className={inside}>{figures}</div> : <Link key={sort} to={to} aria-current={open || undefined} className={cn(inside, "focus-visible:outline-offset-1")}>{figures}</Link>}
    </li>
  );
});

/** Set to the right, in digits of one width: a digit more is put in front, and those that were there stay where they are. */
const Figure = ({ children, unit, className }: { children: string; unit?: string; className: string }) => (
  <span className={cn("tabular-nums", className)}>
    {unit !== undefined && <span data-tint className="tint" />}
    <span key={children.length}>{children}</span>
    {unit && <span className="sr-only">{unit}</span>}
  </span>
);
