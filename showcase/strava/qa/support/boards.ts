import { setTimeout as sleep } from "node:timers/promises";
import type { Answer, Athlete, Type } from "./api.ts";
import { SHARDS, sql } from "./stack.ts";

// The leaderboards against Postgres. What a board should be is added up here, from rows, for the day it is asked on.

export const TYPES = ["RUN", "RIDE"] as const;
export const REGIONS = ["world", "GB", "NO", "ZA", "KE"] as const;
export const WINDOWS = { day: 1, week: 7, month: 30, "all-time": Infinity } as const;
export type Window = keyof typeof WINDOWS;
export interface Board {
  type: Type;
  region: string;
  window: Window;
}
export const nameOf = (b: Board) => `${b.type} ${b.region} ${b.window}`;
export const boardsOf = (regions: readonly string[] = REGIONS): Board[] =>
  TYPES.flatMap((type) => regions.flatMap((region) => (Object.keys(WINDOWS) as Window[]).map((window) => ({ type, region, window }))));

/** An activity that counts. */
export interface Effort {
  athlete: string;
  activity: string;
  country: string;
  type: string;
  day: string; // UTC
  metres: number;
}
const efforts = (rows: string[][]): Effort[] =>
  rows.map(([athlete, activity, country, type, day, metres]) => ({ athlete, activity, country, type, day, metres: Number(metres) })).sort((a, b) => (a.athlete + a.activity < b.athlete + b.activity ? -1 : 1));

/** What leaderboard-service has: a board is the sum of `metres` where `counts`. */
export const fromEfforts = async () =>
  efforts(await sql(["leaderboard"], "/* efforts */ SELECT athlete_id, activity_id, country, type, to_char(day, 'YYYY-MM-DD'), metres FROM efforts WHERE counts AND metres > 0"));
/** What was saved, on the shards: the truth that leaderboard-service hears of through Kafka. */
export const fromActivities = async () =>
  efforts(await sql(SHARDS, `/* activities */ SELECT a.athlete_id, a.id, p.country, a.type, to_char(a.ended_at AT TIME ZONE 'UTC', 'YYYY-MM-DD'), a.distance_m
    FROM activities a JOIN athletes p ON p.id = a.athlete_id WHERE a.state = 'COMPLETE' AND a.distance_m > 0`));

/** Where the two differ: lost, or counted though it isn't there, or not as it is. Empty when all is told. */
export function untold(saved: Effort[], told: Effort[]): string[] {
  const key = (e: Effort) => `${e.athlete}/${e.activity}`;
  const text = (e?: Effort) => (e ? `${e.type} ${e.metres} m on ${e.day}` : "nothing");
  const [a, b] = [saved, told].map((list) => new Map(list.map((e) => [key(e), e])));
  if (a.size !== saved.length || b.size !== told.length) return ["an activity is there twice"];
  return [...new Set([...a.keys(), ...b.keys()])].filter((k) => text(a.get(k)) !== text(b.get(k))).map((k) => `${k}: saved ${text(a.get(k))}, counted ${text(b.get(k))}`);
}

export interface Entry {
  rank: number;
  athleteId: string;
  metres: number;
}
export const utcDay = (ms: number) => new Date(ms).toISOString().slice(0, 10);

/** The board as it should be: the furthest first; of equal metres the id that sorts later. */
export function expected(all: Effort[], { type, region, window }: Board, today: string): Entry[] {
  const first = WINDOWS[window] === Infinity ? "" : utcDay(Date.parse(today) - (WINDOWS[window] - 1) * 86_400_000);
  const sums = new Map<string, number>();
  for (const e of all) if (e.type === type && (region === "world" || e.country === region) && e.day >= first && (!first || e.day <= today)) sums.set(e.athlete, (sums.get(e.athlete) ?? 0) + e.metres);
  return [...sums].sort(([a, x], [b, y]) => y - x || (a < b ? 1 : -1)).map(([athleteId, metres], i) => ({ rank: i + 1, athleteId, metres }));
}

/** What is wrong with a board that was answered; null if it is right. */
export function wrong(answer: { entries: Entry[]; me: Entry | null }, should: Entry[], caller: string, limit = 100): string | null {
  const text = (list: Entry[]) => list.map((e) => `${e.rank}. ${e.athleteId} ${e.metres}`).join(", ") || "empty";
  const [is, be] = [text(answer.entries), text(should.slice(0, limit))];
  if (is !== be) return `is ${is}; should be ${be}`;
  const [me, mine] = [answer.me, should.find((e) => e.athleteId === caller)].map((e) => (e ? text([e]) : "no place"));
  return me === mine ? null : `${caller}'s place is ${me}; should be ${mine}`;
}

export interface Asked {
  board: Board;
  asked: number;
  answered: number;
  answer: Answer;
}
export async function ask(who: Athlete, board: Board): Promise<Asked> {
  const asked = Date.now();
  const answer = await who.call("GET", `/api/leaderboards/${board.type}?region=${board.region}&window=${board.window}&limit=100`);
  return { board, asked, answered: Date.now(), answer };
}

/** What is wrong with the boards right now, against rows; a board on the turn of a UTC day may be of either day. */
export async function wrongNow(who: Athlete, boards: Board[], truth: () => Promise<Effort[]>): Promise<string[]> {
  const before = await truth();
  const all = await Promise.all(boards.map((b) => ask(who, b)));
  return all.flatMap((a) => {
    if (a.answer.status !== 200) return [`${nameOf(a.board)}: ${a.answer.status} ${a.answer.body?.code ?? ""}`];
    const found = [a.asked, a.answered].map((t) => wrong(a.answer.body, expected(before, a.board, utcDay(t)), who.id));
    return found.includes(null) ? [] : [`${nameOf(a.board)}: ${found[0]}`];
  });
}

export const place = async (who: Athlete, board: Board): Promise<number> => {
  const { answer } = await ask(who, board);
  if (answer.status !== 200) throw new Error(`${nameOf(board)}: ${answer.status} ${answer.body?.code ?? ""}`);
  return answer.body.me?.metres ?? 0;
};

/**
 * Asks for boards over and over, and looks at the rows beside it. `judge` then holds every answer that was a board against
 * what the rows were at that moment, or up to 5 s before for one that is merged. While nothing is lost a board is never less
 * than that: so a board served before it was whole is found, however short the moment was.
 */
export class Watch {
  readonly answers: Asked[] = [];
  private readonly truths: { from: number; rows: Effort[] }[] = [];
  private readonly who: Athlete;
  private readonly boards: Board[];
  private going = true;
  private work: Promise<unknown> = Promise.resolve();

  constructor(who: Athlete, boards: Board[]) {
    this.who = who;
    this.boards = boards;
  }

  async begin() {
    await this.look();
    const rows = async () => {
      while (this.going) {
        await sleep(400);
        await this.look();
      }
    };
    // Four at a time, so that each board is asked about several times a second and the app isn't kept busy with this.
    const boards = async (nth: number) => {
      for (let i = nth; this.going; i += 4) {
        const board = this.boards[i % this.boards.length];
        const asked = Date.now();
        this.answers.push(await ask(this.who, board).catch((e) => ({ board, asked, answered: Date.now(), answer: { status: 0, body: { code: e.message } } })));
        await sleep(25);
      }
    };
    this.work = Promise.all([rows(), ...[0, 1, 2, 3].map(boards)]);
    this.work.catch(() => {});
  }

  private async look() {
    const from = Date.now();
    const rows = await fromEfforts();
    if (JSON.stringify(rows) !== JSON.stringify(this.truths.at(-1)?.rows)) this.truths.push({ from, rows });
  }

  async end() {
    this.going = false;
    await this.work;
    await this.look();
  }

  /** The boards that were wrong. `from`: only answers to questions asked since then. */
  judge(from = 0): string[] {
    return judge(this.answers.filter((a) => a.asked >= from), this.truths, this.who.id);
  }

  /** When the first board came after a moment, and how many answers said that it is being put together. */
  since = (from: number) => {
    const later = this.answers.filter((a) => a.asked >= from);
    return { firstBoard: later.find((a) => a.answer.status === 200), refused: later.filter((a) => a.answer.status === 503), other: later.filter((a) => ![200, 503].includes(a.answer.status)) };
  };
}

/** From a board's first 200 on it is there: what was answered to questions about it after that and wasn't a board. */
export function goneAgain(answers: Asked[]): string[] {
  const there = new Map<string, number>();
  for (const a of answers) if (a.answer.status === 200) there.set(nameOf(a.board), Math.min(a.answered, there.get(nameOf(a.board)) ?? Infinity));
  return answers.filter((a) => a.answer.status !== 200 && a.asked > (there.get(nameOf(a.board)) ?? Infinity))
    .map((a) => `${nameOf(a.board)}: ${a.answer.status} ${a.answer.body?.code ?? ""} ${((a.asked - there.get(nameOf(a.board))!) / 1000).toFixed(1)} s after it was there`);
}

export function judge(answers: Asked[], truths: { from: number; rows: Effort[] }[], caller: string): string[] {
  return answers.filter((a) => a.answer.status === 200).flatMap((a) => {
    const stale = a.board.window === "week" || a.board.window === "month" ? 5000 : 0;
    // Rows are looked at every 400 ms or so, and a board is written just before its row is committed.
    const held = truths.filter((t, i) => t.from <= a.answered + 1500 && (truths[i + 1]?.from ?? Infinity) >= a.asked - stale - 1500);
    const found = held.flatMap((t) => [a.asked, a.answered].map((at) => wrong(a.answer.body, expected(t.rows, a.board, utcDay(at)), caller)));
    return found.includes(null) ? [] : [`${new Date(a.answered).toISOString().slice(11, 23)} ${nameOf(a.board)}: ${found[0] ?? "no rows to compare with"}`];
  });
}
