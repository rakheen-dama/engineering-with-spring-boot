import type { SheetHead, SheetsAnswer } from "./api.ts";
import type { Seen } from "./board-watch.ts";
import { DAY, sheetsAt, windowAt, type Kind, type Span } from "./times.ts";

// The truth: the test's own list of every loan it handed in, counted by its own code. Nothing of the product is used here.

export interface Loan {
  titleId: string;
  /** When it was lent, ms since 1970. */
  at: number;
}
export type Counted = [titleId: string, loans: number];

/** Ids are ASCII, so comparing the text compares the bytes. */
const byId = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);
/** Most loans first, equal counts by the bytes of the id. */
export const inOrder = (a: Counted, b: Counted) => b[1] - a[1] || byId(a[0], b[0]);

export class Truth {
  private readonly loans: Loan[] = [];
  /** Every title it speaks for, also one of which nothing may count. */
  readonly titles = new Set<string>();

  add(loans: Loan[]): this {
    for (const loan of loans) {
      this.loans.push(loan);
      this.titles.add(loan.titleId);
    }
    return this;
  }
  /** Titles that were tried and refused: none of their loans may be anywhere. */
  nothingOf(...titles: string[]) {
    for (const t of titles) this.titles.add(t);
  }
  get size() {
    return this.loans.length;
  }
  total = ({ start, end }: Span) => this.loans.reduce((n, l) => n + (l.at >= start && l.at < end ? 1 : 0), 0);
  count({ start, end }: Span): Map<string, number> {
    const counts = new Map<string, number>();
    for (const { titleId, at } of this.loans) if (at >= start && at < end) counts.set(titleId, (counts.get(titleId) ?? 0) + 1);
    return counts;
  }
  top = (span: Span, keep = 1000): Counted[] => [...this.count(span)].sort(inOrder).slice(0, keep);
}

const few = (all: string[]) => (all.length > 12 ? [...all.slice(0, 12), `and ${all.length - 12} more`] : all);

/**
 * What a snapshot says about the truth's titles that isn't so. `everyOne` is ACCEPTANCE.md's "exact": each of them that has loans in the window is
 * listed. Without it a title may be missing only if it doesn't belong among those listed.
 */
export function differences(seen: Seen, truth: Truth, { everyOne = true } = {}): string[] {
  const wrong: string[] = [];
  const counts = truth.count(windowAt(seen.window, seen.computedAt));
  const listed = new Map(seen.rows);
  for (const [id, loans] of seen.rows) if (truth.titles.has(id) && loans !== (counts.get(id) ?? 0)) wrong.push(`${id}: ${loans} on the board, ${counts.get(id) ?? 0} handed in`);
  const last = seen.rows.length === 1000 ? seen.rows.at(-1)! : undefined;
  for (const own of counts) if (!listed.has(own[0]) && (everyOne || !last || inOrder(own, last) < 0)) wrong.push(`${own[0]}: not listed, and ${own[1]} were handed in`);
  const [shown, right] = [seen.rows.filter(([id]) => truth.titles.has(id)).map(([id]) => id), [...counts].sort(inOrder).map(([id]) => id).filter((id) => listed.has(id))];
  const at = shown.findIndex((id, i) => id !== right[i]);
  if (!wrong.length && at >= 0) wrong.push(`the order: ${shown[at]} where ${right[at]} belongs`);
  return few(wrong).map((w) => `${seen.window}, revision ${seen.revision}: ${w}`);
}

/** The first of a whole list that isn't the truth's. */
export function listDifferences(seen: Seen, right: Counted[]): string[] {
  const wrong: string[] = [];
  if (seen.rows.length !== right.length) wrong.push(`${seen.rows.length} titles instead of ${right.length}`);
  right.forEach(([id, loans], i) => {
    const row = seen.rows[i];
    if (row && (row[0] !== id || row[1] !== loans)) wrong.push(`rank ${i + 1}: ${row[0]} with ${row[1]} instead of ${id} with ${loans}`);
  });
  return few(wrong).map((w) => `${seen.window}, revision ${seen.revision}: ${w}`);
}

/** All loans of a list against its rows: together they are the total, unless the list is full and there may be more below. */
export const totalIsOff = (loans: number, rows: number[]): boolean => {
  const sum = rows.reduce((a, b) => a + b, 0);
  return rows.length < 1000 ? sum !== loans : sum > loans;
};
/** How the totals grew: by the truth's loans in each window, and by what the desks handed in meanwhile. Not said of a window that is another one by now, nor of the last 60 minutes, which loans leave. */
export const totalDifferences = (before: Seen[], after: Seen[], truth: Truth, desks: number): string[] =>
  after.flatMap((now) => {
    const was = before.find((b) => b.window === now.window);
    if (!was || was.start !== now.start || now.window === "last-60-minutes") return [];
    const right = truth.total(windowAt(now.window, now.computedAt)) + desks;
    return now.loans - was.loans === right ? [] : [`${now.window}, revision ${now.revision}: ${was.loans} loans in all, then ${now.loans}, and ${right} were handed in`];
  });

/** The list of sheets against the network's calendar: which there are, in which order, from when to when, and how long they are open. */
export function calendarDifferences(answer: SheetsAnswer): string[] {
  const show = (s: { kind: string; id: string }, start: number, end: number, until: number) => `${s.kind} ${s.id} from ${new Date(start).toISOString()} to ${new Date(end).toISOString()}, open until ${new Date(until).toISOString()}`;
  const right = sheetsAt(Date.parse(answer.computedAt)).map((s) => show(s, s.start, s.end, s.end + 7 * DAY));
  const listed = answer.sheets.map((s) => show(s, Date.parse(s.start), Date.parse(s.end), Date.parse(s.openUntil)));
  return few(Array.from({ length: Math.max(right.length, listed.length) }, (_, i) => i).filter((i) => right[i] !== listed[i]).map((i) => `${listed[i] ?? "nothing"} instead of ${right[i] ?? "nothing"}`));
}

/** How the sheets grew, against what was handed in since: total and "came in later" alike, because every one of them was over by then. */
export function growthDifferences(before: SheetHead[], after: SheetHead[], truth: Truth): string[] {
  return few(after.flatMap((now) => {
    const was = before.find((s) => s.kind === now.kind && s.id === now.id);
    if (!was) return []; // it closed meanwhile
    const grew = truth.total({ start: Date.parse(now.start), end: Date.parse(now.end) });
    const wrong = [];
    if (now.loans - was.loans !== grew) wrong.push(`sheet ${now.kind} ${now.id} grew by ${now.loans - was.loans} loans, and ${grew} were handed in`);
    if (now.cameInLater - was.cameInLater !== grew) wrong.push(`sheet ${now.kind} ${now.id}: "came in later" grew by ${now.cameInLater - was.cameInLater}, and ${grew} came in later`);
    return wrong;
  }));
}
export const findSheet = (all: SheetHead[], kind: Kind, id: string): SheetHead => {
  const found = all.find((s) => s.kind === kind && s.id === id);
  if (!found) throw new Error(`there is no sheet ${kind} ${id}`);
  return found;
};
