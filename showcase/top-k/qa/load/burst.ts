// So many loans at once, and a small table of how it went; with readers beside it, if wanted. Not a journey.
//   node load/burst.ts [loans=100000] [connections=50] [loans a request=100] [readers=0]
//   Several sizes by commas, one after the other. A reader asks for a board's first hundred every 2 s, as a page does.
// Times mean something on a quiet machine only.
import { askBoard } from "../support/api.ts";
import { last202, lastAcceptedAt, overConnections } from "../support/desk.ts";
import { inRequestsOf, lent, popular, shuffled, titlesOnEveryShard } from "../support/loans.ts";
import { WINDOWS } from "../support/times.ts";
import { check, main } from "../exploratory/lib.ts";

const [sizes, connections, size, readers] = [(process.argv[2] ?? "100000").split(",").map(Number), ...[50, 100, 0].map((d, i) => Number(process.argv[3 + i] ?? d))] as [number[], number, number, number];

await main(async ({ desk, truth, exact, signal, watch }) => {
  const table: Record<string, object> = {};
  for (const [i, loans] of sizes.entries()) {
    let on = true;
    const read: { status: number; took: number }[] = [];
    const reading = Promise.all(Array.from({ length: readers }, async (_, r) => {
      await new Promise((ok) => setTimeout(ok, (r * 2000) / readers));
      while (on) {
        const answer = await askBoard(WINDOWS[r % 4], 100);
        read.push({ status: answer.status, took: answer.got - answer.sent });
        await new Promise((ok) => setTimeout(ok, Math.max(0, answer.sent + 2000 - Date.now())));
      }
    }));
    const from = Date.now();
    const all = shuffled(lent(popular(titlesOnEveryShard(`burst${i}`, 40), loans), () => from));
    const began = Date.now();
    const receipts = await overConnections(desk, inRequestsOf(size, all), connections, { signal, lenient: true });
    truth.add(all);
    const boards = await exact(`${loans} loans`, receipts, 120);
    on = false;
    await reading;
    const handedIn = (last202(receipts) - began) / 1000;
    const tries = receipts.flatMap((r) => r.tries);
    const took = tries.filter((t) => t.status === 202).map((t) => t.got - t.sent).sort((a, b) => a - b);
    const reads = read.map((r) => r.took).sort((a, b) => a - b);
    const at = (list: number[], part: number) => list[Math.min(list.length - 1, Math.floor(part * list.length))] ?? null;
    const behind = Math.max(0, ...watch.since(began).filter((s) => s.status === 200).map((s) => s.serverTime - s.countedUpTo));
    table[`${loans} loans`] = {
      requests: receipts.length, "sent again": tries.length - receipts.length, "handed in s": Number(handedIn.toFixed(1)), "loans/s": Math.round(loans / handedIn), "202 p50 ms": at(took, 0.5), "p99 ms": at(took, 0.99),
      "counted after s": boards ? Number(((Math.max(...boards.map((b) => b.got)) - last202(receipts)) / 1000).toFixed(1)) : null, "furthest behind s": Number((behind / 1000).toFixed(1)),
      ...(readers ? { reads: read.length, "not 200": read.filter((r) => r.status !== 200).length, "read p50 ms": at(reads, 0.5), "read p99 ms": at(reads, 0.99) } : {}),
    };
    check(lastAcceptedAt(receipts) < Infinity, `${loans} loans: every request has its 202`);
    if (readers) check(!read.some((r) => r.status !== 200), `${loans} loans: every reader got a board all the while`, `${read.filter((r) => r.status !== 200).length} of ${read.length} didn't`);
  }
  console.log(`${connections} connections, ${size} loans a request, ${readers} readers`);
  console.table(table);
});
