// What audit.ts asks each shard, by the tables of contracts/counting.md. In a file of its own so that checks/shards.ts can try it on a real Postgres.

const month = (day: string) => `date_trunc('month', ${day} AT TIME ZONE :'zone') AT TIME ZONE :'zone'`;
const totals = (kind: string, table: string, start: string) =>
  `SELECT coalesce(t.start, b.start), b.loans, t.loans FROM (SELECT ${start} AS start, sum(loans) AS loans FROM ${table} GROUP BY 1) b FULL JOIN (SELECT start, loans FROM window_totals WHERE kind = '${kind}' AND loans <> 0) t USING (start) WHERE b.loans IS DISTINCT FROM t.loans LIMIT 5`;
/** Each finds rows only if something is wrong. */
export const BOOKS: [string, string, string][] = [
  ["audit-months", "a title's months are the sum of its days", `SELECT coalesce(m.title_id, d.title_id), d.loans, m.loans FROM loans_by_month m FULL JOIN (SELECT title_id, ${month("day")} AS month, sum(loans) AS loans FROM loans_by_day GROUP BY 1, 2) d USING (title_id, month) WHERE m.loans IS DISTINCT FROM d.loans LIMIT 5`],
  ["audit-hour", "the running sum is the sum of the window's 60 minutes", `SELECT coalesce(h.title_id, m.title_id), m.loans, h.loans FROM loans_last_hour h FULL JOIN (SELECT title_id, sum(loans) AS loans FROM loans_by_minute, window_position w WHERE loans_by_minute.minute > w.minute - interval '60 minutes' AND loans_by_minute.minute <= w.minute GROUP BY 1) m USING (title_id) WHERE h.loans IS DISTINCT FROM m.loans LIMIT 5`],
  ["audit-total-hours", "each hour's total is that of its titles", totals("hour", "loans_by_hour", "hour")],
  ["audit-total-days", "each day's", totals("day", "loans_by_day", "day")],
  ["audit-total-months", "each month's", totals("month", "loans_by_month", "month")],
  ["audit-total-ever", "and ever's", totals("ever", "loans_ever", "'1970-01-01T00:00:00Z'::timestamptz")],
  ["audit-aside", "nothing was set aside", "SELECT id, reason, loans FROM set_aside LIMIT 5"],
  ["audit-gaps", "there is no gap", "SELECT id, reason, from_offset FROM gaps LIMIT 5"],
];
/** What a title has in ever beyond its months: the opening figure, and nothing else. */
export const EVER = "/* audit-ever */ SELECT e.title_id, e.loans - coalesce(sum(m.loans), 0) FROM loans_ever e LEFT JOIN loans_by_month m USING (title_id) GROUP BY e.title_id, e.loans";
