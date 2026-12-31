import type { Row } from "./types.ts";

/** A title in its place. Rank and loans are null while its row is held though it has left the list: nobody told its count. */
export interface Placed { titleId: string; title: string | null; author: string | null; slot: number; rank: number | null; loans: number | null }

/** Held: every row keeps its place and only the figures change. New titles wait until the rows are let go. */
export function arrange(before: Placed[], titles: Row[], held: boolean): Placed[] {
  if (!held || before.length === 0) return titles.map((t, slot) => ({ ...t, slot }));
  const now = new Map(titles.map((t) => [t.titleId, t]));
  return before.map((row) => {
    const t = now.get(row.titleId);
    return t ? { ...t, slot: row.slot } : { ...row, rank: null, loans: null };
  });
}

export interface Place { x: number; y: number; w: number; h: number; /** Lettering, in px. */ font: number; big: boolean; /** Title and author under each other. */ two: boolean }
export interface Shelf { at: (slot: number) => Place; /** How many there is room for. */ room: number; height: (rows: number) => number }

const TEN = 10;
const block = (from: number, x: number, y: number, w: number, pitch: number, gap: number, font: number, big: boolean, two: boolean) => (slot: number): Place =>
  ({ x: Math.round(x), y: Math.floor(y + (slot - from) * pitch), w: Math.floor(w), h: Math.floor(pitch - gap), font, big, two });

/** Where each place is, for a list this wide. Fixed by the place alone, so nothing moves but what changed its rank. */
export function shelf(width: number, rem: number): Shelf {
  const wide = width >= 60 * rem;
  const middle = width >= 38 * rem;
  const gap = 2.5 * rem;
  const pitch = wide ? 3.75 * rem : 4.875 * rem;
  const small = wide ? pitch / 2 : 3.125 * rem;
  const bigWidth = wide ? (width - gap) * 0.55 : width;
  const ten = block(0, 0, 0, bigWidth, pitch, 0.375 * rem, (middle ? 1.3125 : 1.0625) * rem, true, true);
  const beside = wide ? 2 * TEN : 0;
  const side = block(TEN, bigWidth + gap, 0, width - bigWidth - gap, small, 0, 0.9375 * rem, false, false);
  const first = TEN + beside;
  const columns = wide ? 3 : middle ? 2 : 1;
  const each = Math.ceil((100 - first) / columns);
  const columnWidth = (width - (columns - 1) * gap) / columns;
  const top = TEN * pitch + (wide ? 1.75 : 0.75) * rem;
  const below = (slot: number) => {
    const column = Math.floor((slot - first) / each);
    return block(first + column * each, column * (columnWidth + gap), top, columnWidth, small, 0, (wide ? 0.9375 : 1) * rem, false, !wide)(slot);
  };
  return {
    at: (slot) => (slot < TEN ? ten(slot) : slot < first ? side(slot) : below(slot)),
    room: 100,
    height: (rows) => Math.round(rows <= TEN ? rows * pitch : rows <= first ? TEN * pitch : top + Math.min(rows - first, each) * small),
  };
}

/** A screen on a wall: the ten, and as many again beside or below them where there is room to read them from afar. */
export function wallShelf(width: number, height: number): Shelf {
  const wide = width > height * 1.1;
  const tall = !wide && height > width * 1.35 && height > 1100;
  const pitch = height / (tall ? TEN * 1.6 : TEN);
  const small = tall ? pitch * 0.6 : pitch;
  const gap = width * 0.03;
  const bigWidth = wide ? (width - gap) * 0.58 : width;
  const font = (p: number, w: number, share: number) => Math.round(Math.min(p * share, w * 0.045));
  const ten = block(0, 0, 0, bigWidth, pitch, pitch * 0.09, font(pitch, bigWidth, 0.36), true, true);
  const rest = block(TEN, wide ? bigWidth + gap : 0, wide ? 0 : TEN * pitch, wide ? width - bigWidth - gap : width, small, 0, font(small, wide ? width - bigWidth - gap : width, wide ? 0.29 : 0.36), false, true);
  return { at: (slot) => (slot < TEN ? ten : rest)(slot), room: wide || tall ? 2 * TEN : TEN, height: () => height };
}
