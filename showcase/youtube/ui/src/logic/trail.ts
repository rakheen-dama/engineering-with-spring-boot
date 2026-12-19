// The quality trail: which quality each stretch of the clip was shown in. Painted from the size of the picture that was on
// the screen, not from what the player asked for or means to show. Seen twice, the later time counts.

export interface Stretch {
  quality: string;
  from: number;
  to: number;
}

/** Two marks this close are one line: clocks and pieces don't meet to the millisecond. */
const TOUCHING = 0.05;

export function paint(trail: Stretch[], quality: string, from: number, to: number): Stretch[] {
  if (!(to > from)) return trail;
  const kept = trail.flatMap((s) => [
    { ...s, to: Math.min(s.to, from) },
    { ...s, from: Math.max(s.from, to) },
  ].filter((part) => part.to - part.from > 1e-3));
  const joined: Stretch[] = [];
  for (const s of [...kept, { quality, from, to }].sort((a, b) => a.from - b.from)) {
    const last = joined.at(-1);
    if (last && last.quality === s.quality && s.from - last.to <= TOUCHING) last.to = Math.max(last.to, s.to);
    else joined.push({ ...s });
  }
  return joined;
}

export interface Shown {
  trail: Stretch[];
  /** The picture that has been on the screen since `at`; null while nothing plays from there. */
  at: number | null;
  quality: string | null;
}
export const nothingShown: Shown = { trail: [], at: null, quality: null };

/** The clip's clock now says `time`, with a picture of this quality; `jumped`: it got there without playing. */
export function shownUntil(shown: Shown, time: number, quality: string | null, jumped = false): Shown {
  const played = !jumped && shown.at !== null && shown.quality !== null && time > shown.at;
  return { trail: played ? paint(shown.trail, shown.quality!, shown.at!, time) : shown.trail, at: time, quality };
}

/** For somebody who can't see the strip. */
export const told = (trail: Stretch[], clock: (s: number) => string) =>
  trail.length ? trail.map((s) => `${s.quality} from ${clock(s.from)} to ${clock(s.to)}`).join(", ") : "nothing played yet";
