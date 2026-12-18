# Acceptance: Thistlewick (scaling-reads showcase)

The user journeys approved with [PLAN.md](PLAN.md) on 2026-12-18 (J7 step 3 corrected the
same day, see PLAN.md's last paragraph). QA runs them as they are written; a
journey that fails is a finding about the app, so fix agents never edit this file.

Set-up: `run.sh up` (pages expire after 60 s ± 10% locally). Each journey makes its own products (except where it says
*the trowel*) and closes product pages it no longer needs, since an open one reads every 2 s. How things are counted:
- **Queries:** `calls` of the product-page statement in `pg_stat_statements`, before and after. It counts only statements
  that succeeded **[docs]**.
- **Commands per key:** `HMGET` lines of `redis-cli MONITOR`, without those marked `lua` **[docs]**. MONITOR slows Redis, so it
  runs only in J4.
- **Copies:** `GET /api/products/{id}/copies`. **Books:** `GET /api/products/{id}/check` counts the reviews and compares them
  with the summary and every cached copy; it must agree at the end of every journey.

## J1. Browse and read.
1. On Catalogue, open "Hand tools", order by rating. → 24 products, best first; "Show more" brings 24 others, none twice.
2. In the Stock room add a product "J1 …" for 24.50. → Listed in its category with no reviews. A price of −1 or 1.999: 400
   naming `price`, nothing added.
3. Open it, then read it 20 more times. → The first says "rebuilt, 1 query", the other 20 "from the cache". Queries: +1.

## J2. A review shows up at once, everywhere.
1. alice and bob have the same product open, all 8 copies hold version n.
2. alice sends 4 stars and a comment. → 201 "8 of 8 copies marked"; her page shows it; version n + 1.
3. Right after the answer, read the page 40 times through the API. → All 40 show the review and version n + 1. Queries: +1.
4. → bob's page shows it within 3 s without a reload. The list shows the new rating and count on its next load.
5. alice sends the same review again (the answer was "lost"). → Same figures, count unchanged.
6. Shopkeeper changes the price. → 40 of 40 reads show it.

## J3. A hot page expires, and 300 people want it.
1. Read the trowel once, close the page, wait until no copy is left (at most 66 s).
2. "Everybody at once", 300 visitors. → 300 answers, all 200 and the same version; exactly 1 "rebuilt". Queries: +1.
3. Run it again at once. → 300 from the cache. Queries: +0.

## J4. A hot product is spread over its copies.
1. Read a product once. Start MONITOR. "Steady stream": 200 reads/s for 10 s, all on it, no reviews.
2. → 2,000 answers, all from the cache. MONITOR: 2,000–2,010 `HMGET`s on 8 different keys, each of them 170 to 330 (250
   expected). Queries: +0.

## J5. Reviews while everybody is reading.
1. "Steady stream": 200 reads/s for 20 s on one product, a review every second by 20 different visitors.
2. → 4,000 answers, no error. **Answers older than a confirmed review: 0.** Queries: at least 1 and at most 41, for 4,000 reads.
3. → Count = before + 20; `pending_refreshes` is empty; all copies agree with the books.

## J6. Redis dies under load, then freezes.
1. "Steady stream": 200 reads/s for 60 s, half on one product, the rest over 500, a review every 2 s. After 10 s
   `docker kill` Redis; 20 s later `docker start` it.
2. → Every answer is 200 or 503 `busy`, at most 1% `busy`. Answers older than a confirmed review: 0. While Redis is away never
   more than 14 reads at the database at once, and no request ran out of connections. The badge says the cache is away.
3. → Within 5 s of Redis being healthy, answers come from the cache again. All 30 reviews are counted.
4. `docker pause` Redis. alice reviews a cached product. → 201 within 2 s, "may take a few seconds"; `pending_refreshes` has 1 row.
   bob's reads show the review although Redis still holds the old page.
5. `docker unpause`. → For the next 10 s every read shows the review; within 5 s the row is gone and the copies agree.

## J7. The app is killed in the middle.
1. *A write.* Read a product; pause Redis; alice reviews it; `docker kill` the app. → The review is in Postgres, 1 row in
   `pending_refreshes`: the state a death between commit and mark leaves behind.
2. Unpause Redis, start the app, within 50 s of the first read. → Healthy within 60 s. **The very first read shows the
   review**; within 5 s the row is gone.
3. *A rebuild.* Pause Postgres; ask for a product that isn't cached; as soon as `product:<id>:rebuild` exists in Redis,
   `docker kill` the app. Unpause Postgres. → While no app runs: queries +1 at most, the one the killed app had already sent.
   Start the app. → The first read answers 200 within 3 s; from there queries +1; 8 copies.

## J8. Postgres goes away.
1. Read product A; B was never read. `docker stop` Postgres.
2. Within 40 s: → 20 of 20 reads of A are 200 from the cache. B: 503 `database-unavailable` within 5 s; its screen says so.
   A review of A: 503, and it is in no copy. `traffic` is UP, `readiness` DOWN, the banner names the database.
3. Start it. → Within 60 s B loads, the same review goes through, and the books agree. No process restarted by itself.
