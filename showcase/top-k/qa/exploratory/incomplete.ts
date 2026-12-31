// A gap in the loans is noticed where it matters: the board's and the sheets' `incomplete`, on every one it touches and on no other. Not a journey.
//   node exploratory/incomplete.ts              writes a gap of an hour, three days ago, into shard 0's table, and takes it out again
//   node exploratory/incomplete.ts unreadable   puts a record into Kafka that can't be read: loan-counter sets it aside itself. That stays: ../run.sh reset
import { board, counting, sheets, type SheetHead } from "../support/api.ts";
import { container, docker } from "../support/infra.ts";
import { sql } from "../support/shards.ts";
import { titlesOnEveryShard } from "../support/loans.ts";
import { addDays, dateOf, HOUR, momentOf, WINDOWS, windowAt } from "../support/times.ts";
import { within } from "../support/wait.ts";
import { attempt, check, main } from "./lib.ts";

const NOWHERE = [Infinity, -Infinity] as const;
/** Which boards and sheets say so, against which should: those that overlap [from, to). */
async function says(from: number, to: number): Promise<string[]> {
  const wrong: string[] = [];
  for (const window of WINDOWS) {
    const b = await board(window, 1);
    const { start, end } = windowAt(window, Date.parse(b.computedAt));
    const should = from < end && to > start;
    if (b.incomplete !== should) wrong.push(`${window} says ${b.incomplete ? "" : "not "}incomplete`);
  }
  const should = (s: SheetHead) => from < Date.parse(s.end) && to > Date.parse(s.start);
  for (const s of (await sheets()).sheets) if ((s.status === "incomplete") !== should(s)) wrong.push(`the sheet ${s.kind} ${s.id} is ${s.status}`);
  return wrong;
}
const becomes = (what: string, from: number, to: number) => attempt(what, async () => {
  let wrong: string[] = [];
  await within(15, "it is said", async () => (wrong = await says(from, to)).length === 0, 500).catch((e) => {
    throw new Error(`${e.message}: ${wrong.join("; ")}`);
  });
});

if (process.argv[2] === "unreadable") {
  await main(async ({ rush, truth, exact }) => {
    const before = (await counting()).setAside.count;
    await docker(["exec", "-i", container("kafka"), "/opt/kafka/bin/kafka-console-producer.sh", "--bootstrap-server", "127.0.0.1:9092", "--topic", "loans"], { input: "this is no loan\n", seconds: 60 });
    await attempt("it is set aside", () => within(30, "the counting room has it", async () => (await counting()).setAside.count === before + 1));
    // Nobody can say when it was lent: any time in the 7 days before it came.
    await becomes("everything a loan of the last 7 days could be in is incomplete", Date.now() - 7 * 24 * HOUR, Date.now());
    const sending = rush(titlesOnEveryShard("aside", 8), 200, 5);
    const receipts = await sending.done;
    truth.add(sending.loans);
    await exact("and counting goes on behind it", receipts, 30);
  });
} else {
  const from = momentOf(addDays(dateOf(Date.now()), -3), "12:00");
  let id = "";
  const remove = async () => {
    if (id) await sql("loans_0", `/* no-gap */ DELETE FROM gaps WHERE id = :'id'::bigint`, { id });
    id = "";
  };
  await main(async () => {
    check((await says(...NOWHERE)).length === 0, "setup: nothing is incomplete yet", (await says(...NOWHERE)).slice(0, 3).join("; "));
    const now = new Date().toISOString();
    [[id]] = await sql("loans_0", `/* gap */ INSERT INTO gaps (partition, reason, from_offset, to_offset, loaned_from, loaned_to, noticed_at) VALUES (0, 'records-expired', 0, 1, :'from'::timestamptz, :'to'::timestamptz, :'now'::timestamptz) RETURNING id`, { from: new Date(from).toISOString(), to: new Date(from + HOUR).toISOString(), now });
    await becomes("the day three days ago, its month if it is over, this month if it isn't, and ever are incomplete, and nothing else", from, from + HOUR);
    check((await counting()).gaps.count === 1, "the counting room shows the gap");
    await remove();
    await becomes("without it nothing is incomplete", ...NOWHERE);
  }, { putBack: remove });
}
