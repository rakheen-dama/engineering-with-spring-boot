// Independent QA: the tables as a whole, after something was broken. Every answer is a list of what is wrong; empty is right.
//   node exploratory/qa-audit.ts [minutes back=60]      looks and changes nothing. On k3d, too: QA_ENV=k3d
import { neverTwo } from "../support/books.ts";
import { cachePassword } from "../support/cluster.ts";
import { K3D } from "../support/env.ts";
import { databaseNow, exec, offersSince, REDIS, ridesSince, sql } from "../support/infra.ts";
import { within } from "../support/wait.ts";

const list = async (what: string, query: string, values: Record<string, string> = {}) => (await sql(query, values)).map((r) => `${what}: ${r.join(" ")}`);

/** What must hold at any moment, over everything requested or offered since then (the database's clock, ms). */
export async function audit(since: number): Promise<string[]> {
  const v = { since: String(since) };
  const from = "to_timestamp(:'since'::numeric / 1000)";
  return [
    ...neverTwo(await offersSince(since), await ridesSince(since)),
    ...await list("a rider has two rides under way", `SELECT rider_id, count(*) FROM rides WHERE status IN ('MATCHING','MATCHED','PICKED_UP') GROUP BY 1 HAVING count(*) > 1`),
    ...await list("a search is open 3 s after its minute", `SELECT id, rider_id, clock_timestamp() - match_by FROM rides WHERE status = 'MATCHING' AND match_by < clock_timestamp() - interval '3 seconds'`),
    ...await list("closed more than 3 s after its minute (only an outage explains it)", `SELECT id, rider_id, ended_at - match_by FROM rides WHERE status = 'NO_DRIVERS' AND ended_at > match_by + interval '3 seconds' AND requested_at >= ${from}`, v),
    ...await list("matched after its minute", `SELECT id FROM rides WHERE matched_at > match_by`),
    ...await list("nobody found before its minute was over", `SELECT id FROM rides WHERE status = 'NO_DRIVERS' AND ended_at < match_by`),
    ...await list("a ride under way whose driver's row says otherwise", `SELECT r.id, r.driver_id, d.ride_id FROM rides r LEFT JOIN drivers d ON d.driver_id = r.driver_id WHERE r.status IN ('MATCHED','PICKED_UP') AND d.ride_id IS DISTINCT FROM r.id`),
    ...await list("a driver on a ride that isn't under way, or isn't theirs", `SELECT d.driver_id, d.ride_id, r.status, r.driver_id FROM drivers d LEFT JOIN rides r ON r.id = d.ride_id WHERE d.ride_id IS NOT NULL AND (r.id IS NULL OR r.status NOT IN ('MATCHED','PICKED_UP') OR r.driver_id <> d.driver_id)`),
    ...await list("a driver holds an offer that was answered, withdrawn or isn't there (rests, or is taken, for nothing)", `SELECT d.driver_id, d.offer_id, o.outcome FROM drivers d LEFT JOIN offers o ON o.id = d.offer_id WHERE d.offer_id IS NOT NULL AND (o.id IS NULL OR o.outcome IS NOT NULL OR o.driver_id <> d.driver_id)`),
    ...await list("the accepted offers and the driver of a ride don't agree", `SELECT r.id, r.status, r.driver_id, count(o.id) FROM rides r LEFT JOIN offers o ON o.ride_id = r.id AND o.outcome = 'ACCEPTED' WHERE r.requested_at >= ${from} GROUP BY r.id HAVING count(o.id) <> (CASE WHEN r.driver_id IS NULL THEN 0 ELSE 1 END) OR bool_or(o.driver_id <> r.driver_id)`, v),
    ...await list("an offer lasts less than 5 s, more than 10 s, or longer than the ride's minute", `SELECT o.id, o.expires_at - o.offered_at FROM offers o JOIN rides r ON r.id = o.ride_id WHERE o.offered_at >= ${from} AND (o.expires_at - o.offered_at NOT BETWEEN interval '5 seconds' AND interval '10 seconds' OR o.expires_at > r.match_by)`, v),
    ...await list("an offer made after the search was over", `SELECT o.id, r.status FROM offers o JOIN rides r ON r.id = o.ride_id WHERE o.offered_at >= ${from} AND o.offered_at > COALESCE(r.matched_at, r.ended_at)`, v),
    ...await list("a driver was asked twice for one ride", `SELECT ride_id, driver_id, count(*) FROM offers WHERE offered_at >= ${from} AND NOT not_pushed GROUP BY 1, 2 HAVING count(*) > 1`, v),
    ...await list("a driver was asked while resting", `SELECT o.driver_id, o.id FROM offers o JOIN LATERAL (SELECT p.expires_at, p.outcome FROM offers p WHERE p.driver_id = o.driver_id AND p.offered_at < o.offered_at ORDER BY p.offered_at DESC LIMIT 1) p ON p.outcome IS NULL AND o.offered_at < p.expires_at WHERE o.offered_at >= ${from}`, v),
  ];
}

/** Everything handed over, and location-service's copy says the same as the drivers' rows. Once nothing changes any more. */
export async function handedOver(seconds = 30): Promise<string[]> {
  const wrong: string[] = [];
  await within(seconds, "the outbox is empty", async () => (await sql("SELECT count(*) FROM outbox"))[0][0] === "0", 500).catch((e) => wrong.push((e as Error).message));
  let differ: string[] = [];
  await within(seconds, "location-service's copy is right", async () => (differ = await copies()).length === 0, 1000).catch(() => wrong.push(...differ));
  return wrong;
}
async function copies(): Promise<string[]> {
  const known = new Map<string, string>();
  // On k3d the container doesn't have the password in its environment: it comes from the Secret, through the script's input.
  const [cli, input] = K3D ? ["valkey-cli", `${cachePassword()}\n`] : ["redis-cli", undefined];
  for (const shard of REDIS) {
    const script = `${K3D ? "read -r LOCATION_REDIS_PASSWORD; " : ""}export REDISCLI_AUTH=$LOCATION_REDIS_PASSWORD; ${cli} --user location --scan --pattern 'geo:driver:*' | while read k; do echo "$k $(${cli} --user location HMGET $k busy version </dev/null | tr '\\n' ' ')"; done`;
    for (const line of (await exec(shard, ["sh", "-c", script], { input })).split("\n").filter(Boolean)) {
      const [key, busy, version] = line.split(" ");
      if (version) known.set(key.slice("geo:driver:".length), `${busy} ${version}`);
    }
  }
  return (await sql("SELECT driver_id, (ride_id IS NOT NULL)::int, version FROM drivers")).filter(([id, busy, version]) => known.has(id) && known.get(id) !== `${busy} ${version}`)
    .map(([id, busy, version]) => `the copy of ${id} says busy/version ${known.get(id)}, the row ${busy} ${version}`);
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const since = (await databaseNow()) - Number(process.argv[2] ?? 60) * 60_000;
  const wrong = [...await audit(since), ...await handedOver(5)];
  const [offers, rides] = [await offersSince(since), await ridesSince(since)];
  console.log(`${rides.length} rides (${Object.entries(Object.groupBy(rides, (r) => r.status)).map(([s, all]) => `${all!.length} ${s}`).join(", ")}), ${offers.length} offers`);
  console.log(wrong.length ? `WRONG:\n${wrong.slice(0, 30).join("\n")}` : "the tables are right");
  process.exit(wrong.length ? 1 : 0);
}
