# Plan: digital-wallet

Source: `system-designs/digital-wallet` (episodes 1–12 + 4b, 7b, 8b, all ✅; last changed in `e5e5035`), read at
`e45821e`. Status: approved 2026-12-18 (see Decisions).

**Scope of this pass:** code, running on Docker Compose, and QA on Compose. Kubernetes, Helm, `DEPLOYMENT.md` and the
cost estimate come in a second pass ("Deferred to the second pass"); nothing about them weighed for or against a
choice below.

Claims about external software marked **[docs]** were checked against the official documentation on 2026-12-18.
**[unchecked]** means I couldn't confirm it. Numbers called *measured* are the lesson's own (Apple M1 Pro, Docker
Desktop, wallet-service on one CPU with 20 connections); numbers marked **[estimate]** are mine.

## Product

**Pennywell**, a wallet app for people and the small shops they buy from. You keep a balance, send money to a friend or
pay a café in a second, top up from a linked card, and cash out to your bank. Pennywell keeps the books itself: every
movement is written as two entries that cancel out, in the same database transaction that moves the money. Three kinds
of people use it: a **person** (Ada, Ben), a **merchant** (Chloe's Café, paid by many people at once), and Pennywell's
own **finance operator**, who checks that the books add up and agree with the bank.

One stand-in plays the outside world and is labelled so everywhere: the **payment network** (cards and bank payouts),
together with a **simulated crowd** of customers. (A quick search found no payments company called Pennywell; it's a
working name.)

**What it shows that the payment-system app (Copperbell) doesn't.** Both have double entry and both deal with lost
answers. In Copperbell the ledger is worked out afterwards from a change stream, and nobody spends from it. Here the
ledger *is* the balance people spend, so the story is concurrency: two people paying each other at once, a shop everyone
pays, one balance that mustn't be spent twice. To avoid showing things twice, this app has no sign-in, no card form, no
settlement file, no discrepancy review, and no change stream.

## Choices

The scenario: one country, one currency, tens of movements per second with peaks of a few hundred (the lesson's target
is 500/s), one Postgres primary, and a payment network that is slow and sometimes silent. A refused payment is better
than a wrong balance.

| Concern | Options in the lesson | Kept | Why (episode / contract / measurement) | Assumptions | Switch to … if |
|---|---|---|---|---|---|
| Moving money | `two-commits` ❌ / `one-transaction` | **one database transaction:** key, locks, check, two entries, both balances, the outgoing event. **Added:** the database refuses an unbalanced movement at commit | ep 2 `OneTransactionTest`; `two-commits` left 3,000 of 5,000 cents | both accounts are in one database | accounts in several databases: the ep 12 saga |
| Two spends of the same money | `none` ❌ / `for-update` | **lock the rows, then check** | ep 3 `ForUpdateTest`: 20 transfers of a fifth of the balance, 5 go through; without locks, all 20 | contended accounts | – |
| Two people paying each other | `request` ❌ / `sorted` | **lock in account-id order.** **Change:** all rows in one statement (`ORDER BY id FOR UPDATE`) | ep 4 `SortedOrderTest`; measured at 64 clients: 694/s and no refusals, against 1/s with 46 deadlocks | – | – |
| Isolation level | `repeatable-read` ❌ / `read-committed` | **read committed** | ep 4b `ReadCommittedTest`; measured at 64 clients: 567/s, against 84/s with 22,357 refusals | the rows are locked first | – |
| The same request twice | `none` ❌ / `check-first` ❌ / `unique-key` | **claim the key in the same transaction** (`ON CONFLICT DO NOTHING`). **Change:** the key is required, and belongs to the user who sent it | ep 5 `UniqueKeyTest`: five copies at once, one transfer, no errors. For the change, see gaps 1 and 2 | – | – |
| An account everyone pays | `locked` ❌ / `sub-accounts` / `async-balance` | **sub-accounts** (8 rows), for merchants and for the wallet's own accounts | ep 10 `SubAccountsTest`; measured at 16 clients: 1,350/s, against 593 locked and 1,173 async (at 64: 1,213, 604, 1,400). The two fixes are level, and this one shows the shop its money at once, with no background job | a shop receives far more often than it spends: a spend locks all its rows | shops spend all day while being paid: `async-balance`, but lock with `FOR NO KEY UPDATE` (see "Found in the lesson") |
| Telling people | `inline` ❌ / `outbox` | **outbox → Kafka → notification-service** | ep 6 `OutboxNotifyTest`: transfers go on while it is down; inline refused 3 of 3 | about a second late is fine | see scope option B |
| When a top-up counts | `on-accept` ❌ / `on-webhook` | **only once the network says the charge succeeded** | ep 7 `CreditOnWebhookTest`: otherwise 5,000 credited for a declined card | people can wait seconds | instant credit as a paid risk: a limit per person, and an account that may go negative |
| A lost answer to a charge | `per-attempt` ❌ / `per-top-up` | **the top-up's id is the network's key**, on every try | ep 7b `PerTopUpKeyTest`: otherwise charged twice | the network honours keys. Stripe drops them after at least 24 h **[docs]**, so we stop resending after 12 h | – |
| Repeated events | `naive` ❌ / `event-id` ❌ / `charge-id` | **one credit per top-up**, whatever arrives. **Change:** an event only says "look now"; what we book is what the network answers when asked | ep 8 `ChargeIdDedupeTest`. Events may come twice, under two ids, or out of order, and the object can be fetched instead **[docs: Stripe]** | one extra read per event | the network limits reads: book from the event's content, as the lesson does |
| Events that never come | `off` ❌ / `poll` | **poll**, the same worker as above | ep 8b `PollReconcileTest` | lookups by our reference | – |
| A cash-out with no answer | `payout-first` ❌ / `compensate-on-timeout` ❌ / `settle-unknown` | **hold the money, ask the bank, and give it back only on a clear no** | ep 9 `SettleUnknownTest`; giving back on a timeout made 2,000 cents out of nothing | – | – |
| Balance reads | `primary` / `replica` ❌ / `replica-lsn` | **primary** | ep 11. A balance is one indexed read; nothing in the lesson shows it as the limit | one primary carries reads and writes | see "Sharding and read replicas" |
| Size of the ledger | `two-commits` ❌ / `two-phase` ❌ / `saga`, 4 shards | **one database** | ep 12; measured on one: 567–1,400/s depending on contention, above the 500/s target | – | see "Sharding and read replicas" |

**Dropped:**
- every ❌ class: `TwoCommits`, `NoLock`, `CheckFirst`, `NoIdempotency`, `InlineNotifier`, `LockedHotAccount`,
  `NaiveEvents`, `EventIdDedupe`, `PayoutFirst`, `CompensateOnTimeout`, `CrossShardTwoCommits`, `TwoPhaseCommit`;
- good code this product doesn't need: `AsyncBalance`, `BalanceApplier`, `pending_postings`, `Saga`, `SagaRelay`,
  `Shards`, `Replica`, `ReadAfter`, the `sys:due-*` accounts, the shard tables and `two_phase_log`;
- account freezing: it exists only so ep 12 has something to compensate, and a top-up to a frozen account would charge
  the card and credit nothing;
- `Options`, every option property, interfaces left with one implementation, all `*Hooks`, `spring-boot-docker-compose`,
  and the load-test code.

### Gaps in the lesson code the product must close

Found by reading the code, not by running it. Each gets a test that fails first.

1. **A transfer works without an `Idempotency-Key`.** A retry then pays twice. Fix: the key is required (400).
2. **All keys share one namespace:** every user's, and the wallet's own (`top-up:<id>`, `payout-settle:<id>`). Someone who
   sends a transfer with the key `top-up:<their pending top-up>` blocks that credit for good: the card is charged and the
   money never arrives. Two users who choose the same key also collide. Fix: unique per (who sent it, key).
3. **A top-up never checks that the account exists.** An unknown id charges the card; the wallet then refuses the credit,
   the event is retried 8 times and the reconciler fails every 30 s. Fix: funding-service asks the wallet for the
   caller's own account before charging. Requests no longer carry an account id for the caller's side.
4. **"Try again" for a cash-out that happens anyway.** If the wallet doesn't answer the hold, the user gets a 503, but
   the row stays and the reconciler completes it 30 s later. A second try under a new key pays out twice. Fix: answer 202
   "requested", and let it finish.
5. **A clear refusal by the network counts as "no answer".** A 4xx to a payout leaves the money on hold and is resent every
   30 s for ever. Fix: refused → give the money back; refused charge → failed.
6. **A payout that comes back after it was paid is only marked `DISCREPANCY`,** and the user's money stays gone. Stripe
   says some failing payouts first show as paid **[docs]**. Fix: a new posting, *returned by the bank* (Open question 1).
7. **The books are compared with the network only in tests.** An event for an unknown top-up is a log line, an unknown
   payout not even that, and amounts are never compared. Fix: the Books screen; a different amount is booked by nobody and
   listed for a person.
8. **Full card and bank account numbers are stored in plain text** (`top_ups.card`, `payouts.bank_account`). Fix: only the
   network's token and the last four digits.
9. **The waiting times don't fit inside each other.** A cash-out can take 12 s, but the gateway gives up at 10 s.
   funding-service gives up on the wallet after 2 s while the wallet may wait 3 s for a lock. Fix: "Timeouts" below.
10. **A Kafka outage holds the relay's transaction open for up to a minute per run:** `send()` blocks for `max.block.ms`,
    60 s by default **[docs]**. It also waits for every acknowledgement one at a time. Fix: 2 s, send in batches, stop at
    the first failure.
11. **An unreadable event stops its partition for ever** (retried without limit). Fix: dead-letter topic for those; keep
    retrying when only the database is down.
12. **Nobody is told their cash-out was paid.** The settling event names only the wallet's own accounts. Events also carry
    no time, so notifications are sorted by when they arrived. Fix: the event names the person and the time.
13. **Anyone inside the network can create money:** `/internal/postings` asks for no credential. Fix: caller tokens.
14. **The wallet can undo its own "append-only".** The service owns the table, and an owner can always grant itself the
    right back **[docs]**. Fix: migrations run as another role.
15. **Two funding instances pick the same rows,** and one slow lookup delays all the others. Fix: claims with
    `SKIP LOCKED` and a small pool of workers.
16. **The stand-in forgets everything on restart.** After `down` and `up` the books could never agree again. Fix: a small
    database.

### Found in the lesson, not used here

`async-balance` can deadlock, I believe (by reading, not reproduced). Writing a payment's entry for the shop makes
Postgres share-lock the shop's row for the foreign key, outside the sorted order. A shop paying a customer holds its own
row `FOR UPDATE`, which conflicts with that lock **[docs]**, and waits for the customer. If the customer is paying the
shop at that moment, each waits for the other. `FOR NO KEY UPDATE` doesn't conflict.

## Services

| Service | From the lesson | Owns (database) | Verdict and reason |
|---|---|---|---|
| **gateway** | gateway | – | **Keep.** The one entry point: the UI from its jar, `/api/**`, who is calling (the account switcher), and the public address for the network's events |
| **wallet-service** | wallet-service | `wallet` | **Keep, and keep whole.** It is the ledger. Accounts, balances and entries change together, so they can't be split. New: people's handles and names, paged activity, the scheduled ledger check |
| **funding-service** | funding-service | `funding` | **Keep.** It waits seconds for a network that is sometimes silent; that must never hold a wallet connection or lock. New: linked cards and banks (tokens), one settling worker, the comparison with the network |
| **notification-service** | notification-service | `notification` | **Keep, with a smaller version offered** (Scope options). It proves the money path doesn't depend on who listens. It is also the only reason for Kafka |
| **outside-world** *(stand-in)* | payment-network, plus the k6 scripts' role | `outside` | **Outside the product.** Network, bank and the simulated crowd in one process: none of them has to be kept from the others |

**Data ownership.** One Postgres instance, a database and a user per service, `CONNECT` revoked from everyone else. The
wallet has two roles: `wallet_owner` runs the migrations (Boot supports a separate Flyway user **[docs]**); `wallet`, used
by the service, may only insert and read movements and entries.

**Fault controls** (the stand-in's own API, reached through the gateway's `/api/demo/**`, off in production):
- *Quiet* (on/off): the network does what it's asked but gives no answer, no lookup and no event. Its events are lost;
- *Lose the next event*, and *Send lost events now*;
- *Send the next event twice, under two ids*;
- *Fail the next payout*; *Send this payout back* (one already paid); *Charge the next card 1.00 too much*;
- the linked test card ending 0002 is always declined.

**Crowd:** *Lunch rush* (40 customers pay one café as fast as they're answered, for 15 s) and *Back and forth* (two people
pay each other, 100 times each way, 32 at a time). Each simulated payment retries with its own key until it has an
answer. The panel then puts what the customers were told next to what the ledger says.

### Sharding and read replicas

**Neither belongs in this product. Both are "switch to … if" notes in `ORIGIN.md`.**

| | Sharding by user (ep 12, the capstone) | Balance reads from a replica (ep 11) |
|---|---|---|
| What it would buy | more writes than one primary can take | fewer reads on the primary |
| Needed now? | No. One database did 567/s into a single ordinary account and up to 1,400/s into a merchant, with the wallet on one CPU. The target is 500/s for the whole product | No. One indexed read per balance |
| Memory | on the same server: three more pools (60 connections, a few MB each **[estimate]**) and no real gain. On servers of their own: 3 × 512 MB of limits, about 120 MiB in use each | one container, 256 MB limit in the lesson, never measured there |
| Complexity | a transfer between shards is *on its way* instead of done, can come back, and adds two system accounts per pair of shards. The books can't be checked in one snapshot. Handles need a directory. The lesson has no way to add a shard later | a "read after" token on every write, sent back by every client, and a fallback. Without it, people see their old balance after paying |
| Switch if | sustained writes pass about half of what the primary is measured to carry, after a bigger machine and partitioned entries | balance reads take a real share of the primary's CPU |

Two cheap things keep the door open: account ids are opaque (no shard number in them, no meaning to clients), and
nothing outside wallet-service knows where an account lives. A replica kept for **failover** is a different matter, and
comes in the second pass.

## Production defaults

Everything the finished apps have: config from the environment, `ProblemDetail` errors with a `code`, OpenAPI, JSON logs
with the trace id, `X-Trace-Id`, Prometheus, graceful shutdown, Flyway, `bootBuildImage` images. Copied from them: the
plain-path filter, the 64 KB body limit, the Tomcat error valve, 502/504 for failing services, the minimum contrast fix
for green, and Frontrow's readiness check, which stays UP when the pool is merely busy. Actuator runs on a port of its
own in all five services, with liveness and readiness there.

**Readiness means "can do its job":** the database only. A Kafka outage must not take the wallet out of service.

**Ready for a second pass:** every address, credential, pool size and timing comes from the environment; images write
only to `/tmp`; nothing assumes one instance; the stand-in is only a URL; topic creation can be switched off.

**Who is calling: an account switcher, not a sign-in.** Copperbell already shows a sign-in, and here it helps to see both
sides of a payment in one window.
- The UI sends the chosen person in a header. The gateway turns it into `X-User-Id`; services believe that only together
  with the gateway's token, and check ownership themselves on every call.
- So only "who are you" is faked, in one class. A verified token replaces it in production. With the switcher off (the
  default outside `run.sh`) every call is refused with 401.
- **Stated limit, and a production blocker:** anyone who can open the page can act as anyone.

**The ledger's own walls** (below the code that should already get it right):
- at commit, a trigger refuses a movement without entries, or whose entries don't add up to zero;
- no ordinary account can go below zero (a check constraint);
- movements and entries can't be changed or deleted by the service's database user;
- a payout is settled or given back once (a unique index); it can be *returned* only if it was settled.

**Trust between services:** every call except health needs a caller token, compared in constant time. The wallet has
two: the gateway's opens the public API only; funding-service's opens postings only. Under Compose the stand-in is on a
separate network and can reach the gateway, not the wallet.

**Secrets** (generated by `run.sh`, no defaults): six database passwords (superuser, `wallet_owner`, four services), two
caller tokens, the webhook secret. The signature check accepts any matching `v1` value, so the network can change secrets.

**Validation:** amounts are whole cents, taken as sent, from 1 to 1,000,000 (10,000.00); top-ups from 1.00; handles
`[a-z0-9-]{3,30}`; names and notes up to 80 characters without NUL; keys up to 255 printable characters; no paying
yourself, the wallet's own accounts or a sub-account.

**Timeouts** (each layer longer than the one inside it; for the whole call, not per read):

| Call | Limit | Tries | Why |
|---|---|---|---|
| wallet-service, one transaction | pool 1 s + key 1.5 s + locks 3 s = **5.5 s** | – | `lock_timeout` 1.5 s counts per lock, `statement_timeout` 3 s covers all the locks in one statement **[docs]**. That `lock_timeout` also ends the wait for another request's key is **[unchecked]**; `statement_timeout` ends it at 3 s in any case, which makes 7 s |
| funding → wallet (posting) | 8 s | 2, same key | longer than either sum |
| funding → network, charge | 5 s | 2, same key | a top-up answers within 11 s (1 s to find the account) |
| funding → network, payout | 5 s | 1 | no answer = unknown; the worker takes over |
| funding → network, lookup | 2 s | next round | – |
| gateway → services | 25 s | none | a cash-out takes at most 1 + 16 + 5 = 22 s |
| outside-world → gateway | 10 s | event retries | – |

In normal use a transfer takes milliseconds: the lesson's slowest 1% took 193 ms with 64 clients on four accounts.

**The settling worker** (funding-service). Every open top-up and cash-out has a `next_check_at`:
- 30 s after it was created (longer than any live request); 5 s after an unanswered payout; *now* when an event arrives;
- every second, workers claim due rows (`FOR UPDATE SKIP LOCKED`), push `next_check_at` forward, commit, and only then ask
  the network, so no connection is held meanwhile and an event that arrives during the lookup isn't lost;
- the wait doubles from 5 s up to a maximum;
- *never heard of it* → send it again under the same key. After 12 h without an outcome → *needs a person*.

**Other jobs:** the relay runs under an advisory lock. The ledger check runs every 10 minutes and on request, one at a
time, in one snapshot with its own time limit, and keeps its results. Retention: sent outbox rows 7 days, network events
30 days, notifications 90 days; movements, entries, top-ups and cash-outs are never deleted.

**Connections:** 20 (wallet), 10 (funding), 5 (notification), 5 (stand-in) = 40, of 60 allowed.

**Known limits** (README): no sign-in; no identity checks or spending limits; one currency; card refunds and disputes
aren't handled; a transfer can't be undone, only sent back; no screen for correcting entries by hand; shops are marked
when the account is opened; the ledger check reads every entry, so a large ledger needs daily closing totals; plain HTTP
between services locally.

## Screens

The top bar has the account switcher (with "Open an account": handle, name, person or shop), the notification bell, the
environment badge, the theme toggle and the lesson link.

1. **Wallet.** The balance, and separately the money on hold for cash-outs. Send money (find someone by handle, amount,
   note), Top up, Cash out, Link a card or bank (the network's test ones). Below: activity, newest first, in pages, with
   who, what and a status word.
   - The key is made when the form opens. If no answer comes: "We didn't get an answer. Send again: it can't be paid
     twice."
2. **Movement.** One payment, top-up or cash-out: its steps as a strip with times (`requested → on hold → sent → paid`,
   or `unconfirmed`, `given back`, `returned by the bank`), how the outcome was learned (event or lookup), and its
   entries as two columns that add up to zero. The other person's balance is never shown.
3. **Money in and out.** The person's top-ups and cash-outs with their state at the network. An unconfirmed one says the
   money is safe on hold and when we ask next.
4. **Books** (operator). Three questions, each with a yes or a list:
   - *Does every movement add up?* Movements out of balance, balances that differ from their entries, the total (0).
   - *Does the money on hold match the open cash-outs?*
   - *Do we agree with the network?* Charged there against credited here, paid there against paid here. Every difference
     has a name (the top-up or cash-out behind it); *unexplained* must be 0.

   Also the wallet's own accounts, what needs a person, and "Check now".
5. **Outside world** (demo only). Banner: "This is not Pennywell." The fault controls, what the network recorded, and the
   crowd with its tally.

**Behind the scenes:** the last 20 calls with trace links, and facts the backend returns on purpose:
- "locked 2 accounts in id order, waited 3 ms; 2 entries, sum 0; one transaction";
- "answered from key: first used 14 s ago, nothing moved";
- "credited to part 5 of 8 of the café's account: no queue on one row";
- "no answer after 5 s: 20.00 stays on hold, asking again at 14:03:22";
- "outcome learned by lookup; the event never came";
- "notification stored 240 ms after the money moved" or "notifications behind: 12 waiting in the outbox".

Never a token, a card number, or another person's balance.

## ACCEPTANCE.md draft

**Shared setup:** `run.sh up` with the local timings below. Each journey opens its own people (fresh handles, called Ada,
Ben and so on here) with a linked card and bank, and tops them up as stated. "Within N s" runs from the step's action.
API steps act as the named person. Every fault is switched off at the end.

**The books, checked at the end of every journey.** Wait until nothing of the journey is in progress, then "Check now":
movements out of balance 0; balances that differ 0; total 0; money on hold equals the open cash-outs; unexplained
difference with the network 0.

**J1. Money in, across and out.**
1. As Ada, top up 100.00 with the working card.
   - Shown as pending at first, and the balance hasn't changed. Within 10 s the balance is 100.00.
2. Send Ben 30.00 with a note.
   - Ada has 70.00 and Ben 30.00 at once. The movement shows two entries, −30.00 and +30.00, sum 0.
3. As Ben, cash out 20.00.
   - The balance is 10.00 at once. Within 10 s the cash-out is `paid`.
   - Ben has notifications for the payment, the cash-out and its arrival, once each, within 5 s of each event.
4. As Ada, top up 50.00 with the declined card, then try to send 70.01.
   - The top-up is `declined` within 10 s, and the balance is still 70.00. The transfer: "You have 70.00" (422).
5. As Carol, open Ada's movement by its address, then Books.
   - 404, then 403.

**J2. Two people pay each other at the same moment.**
1. Ada and Ben have 100.00 each. On Outside world, run *Back and forth* for them (1.00, 100 times each way).
   - Within 30 s: 200 paid, 0 refused, 0 errors. Both have 100.00 again. Each of the 200 payments is one movement.
   - Deadlocks reported by Postgres for the wallet database: no more than before.
2. Dan has 50.00. Through the API, send Ada 20 transfers of 10.00 at once, each with its own key.
   - Exactly 5 answer 201 and 15 answer 422 `insufficient-funds`. Dan has 0.00, Ada 50.00 more.
3. Dan has 50.00 again. At the same moment, cash out 50.00 and send Ben 50.00.
   - Exactly one succeeds. Dan's balance is 0.00, never less.

**J3. The same request, twice.**
1. As Ada, double-click Send for 5.00.
   - One movement.
2. Let the server get the next transfer, but drop the answer before the page sees it.
   - The page says it got no answer. Press Send again: "Already paid at hh:mm:ss, not paid twice". One movement.
3. Through the API, send five copies of one transfer at once, with the same key.
   - One 201 and four 200, all with the same movement id. The money moved once.
4. Use that key again for another amount; then as Ben for a transfer of his own; then send a transfer without a key.
   - 422 `idempotency-key-reused`; 201; 400. Only Ben's moved money.
5. Start a top-up and, before it is credited, send a transfer with the key `top-up:<its id>`.
   - Both go through: the transfer at once, the credit within 10 s.

**J4. The bank goes quiet in the middle of a cash-out.**
1. Ada has 50.00. Turn *Quiet* on and cash out 20.00.
   - Within 8 s: `unconfirmed`, "20.00 is on hold, we're asking the bank". Balance 30.00, on hold 20.00.
   - The network already shows one payout.
2. While it is quiet, try to send 40.00, then repeat the cash-out request with the same key.
   - 422: the held money can't be spent. Then the same cash-out again, and still one payout at the network.
3. Turn *Quiet* off, at most 70 s after step 1.
   - Within 60 s the cash-out is `paid`, learned by lookup. One payout, balance 30.00.
   - *Send lost events now* changes nothing.
4. *Fail the next payout*, and cash out 10.00.
   - Within 10 s: `given back`, balance 30.00, with both movements in the activity.
5. Cash out 10.00. When it is `paid`, press *Send this payout back*.
   - Within 10 s: `returned by the bank`, balance 30.00, and Ada is notified. Its three movements are all there.

**J5. funding-service is killed in the middle of a cash-out.** Triggered from outside.
1. Ada has 50.00. Turn *Quiet* on and cash out 20.00. As soon as the network shows the payout, and no later than 3 s after
   pressing the button, kill funding-service (SIGKILL).
   - The page says it got no answer. The balance is 30.00. Sending Ben 5.00 works.
2. Turn *Quiet* off and start funding-service.
   - Ready within 60 s. Without anyone pressing anything, the cash-out is `paid` within 2 minutes of the start.
   - The network shows one payout. The balance is 25.00.
3. Send the original request again with its key.
   - The same cash-out, `paid`. Still one payout.

**J6. wallet-service is killed in the lunch rush.** Triggered from outside.
1. Open a new shop and run *Lunch rush* on it (0.01 per payment).
2. 5 s after the first payment, kill wallet-service (SIGKILL) and start it again at once.
   - Ready within 60 s. The tally shows payments waiting, then going on.
3. Wait for the rush to end.
   - Within 3 minutes of the start every payment has an answer, and none was given up.
   - Payments told "paid" = movements into the shop = the shop's balance in cents. No key has two movements.
   - What the customers lost together is what the shop gained.
4. As the shop, send its whole balance to a supplier.
   - It goes through in one payment, and the shop has 0.00.

**J7. Nobody is listening; money still moves.** Triggered from outside.
1. Stop notification-service. Send 5 transfers from Ada to Ben.
   - Each is done within 2 s. The bell shows that notifications are unavailable; everything else works.
2. Kill Kafka as well. Send 5 more.
   - Each is done within 2 s. wallet-service stays ready. Behind the scenes shows 5 waiting in the outbox.
3. Start Kafka, then notification-service.
   - Within 2 minutes Ben has exactly 10 notifications for these payments, in the order they happened.

**J8. The network repeats itself, forgets, and gets a sum wrong.**
1. *Lose the next event*, and top up Ada 25.00.
   - Pending at first. Within 45 s it is credited, learned by lookup.
   - *Send lost events now*: the event arrives, and the balance stays the same.
2. *Send the next event twice, under two ids*, and top up 10.00.
   - Within 10 s it is credited once. The network shows two events delivered.
3. *Charge the next card 1.00 too much*, and top up 10.00.
   - Within 10 s the top-up says "we're looking into it". Nothing is credited.
   - Books lists it under *needs a person*, 11.00 there against 10.00 here. Unexplained is still 0.
4. Post an event with a wrong signature to the public webhook address.
   - 400, and nothing changes.

### The journeys against the plan's own limits and timings

| Journey | Adds up as | Allowed |
|---|---|---|
| J1.1, J1.3 | the network settles after 2 s + event under 0.5 s + worker's next round 1 s + lookup and posting = about 4 s | 10 s |
| J1.2 | 30.00 is under the 10,000.00 limit; a transfer is final when it answers | at once |
| J2.1 | nobody can run out: each sends at most the 100.00 they start with. 200 at even 20/s take 10 s (measured: 418–694/s on four accounts, untested on two) | 30 s |
| J2.1 | 32 at a time, pool of 20: 64 clients gave a p99 of 193 ms and no refusals, so the 1 s pool and 1.5 s lock limits have room | 0 refused |
| J2.2 | 50.00 / 10.00 = 5 | exactly 5 |
| J3.5 | there are about 2 s between starting the top-up and the credit. The helper sends the transfer as soon as it has the id | 2 s |
| J4.1 | the payout call gives up at 5 s, and the hold before it takes milliseconds | 8 s |
| J4.3 | lookups at 10, 20, 40 and 80 s after pressing. Quiet ends by 70 s, so the longest wait is from just after 40 to 80 s, plus 3 s = 43 s | 60 s |
| J4.3 | it must be *lookup*: Quiet loses the events, so none can settle it first | – |
| J5.1 | the kill must land before 5 s, when the row would turn `unconfirmed`. The network shows the payout in under 1 s, and the kill is one command | 3 s |
| J5.2 | the row is due 30 s after it was created; funding-service may need 60 s to start. Then 1 s + 2 s lookup + posting = about 5 s after both | 2 min |
| J6.1 | topping up 40 customers with 20.00 each, 10 at a time: about 4 × 4 s = 16 s, before the first payment | – |
| J6.1 | nobody runs out: 20.00 is 2,000 payments of 0.01. At the measured 1,350/s, 40 customers make about 500 each in 15 s | 2,000 each |
| J6.3 | 16 s + 15 s + up to 60 s of restart + the last retries (every 1 s, for at most 120 s) = about 95 s | 3 min |
| J6.2 | all 40 customers have a payment in flight at the kill, so some answers really are lost after the commit | – |
| J7.2 | the relay gives up after 2 s and doesn't touch readiness; transfers never call Kafka | 2 s |
| J7.3 | Kafka's and the service's start, then one batch. Not measured yet (risk 3) | 2 min |
| J8.1 | the first lookup is due at 30 s, + 1 s + 2 s + posting = 34 s | 45 s |

J5 and J6 need the longer test limit (7 minutes). Postgres down, network down (stopped, not quiet) and two copies of each
service are exploratory checks for QA.

### Local-only timings

| Setting | Local (Compose) | Production | Why |
|---|---|---|---|
| `SETTLE_CHECK_MAX` (longest wait between lookups) | 1 min | 1 h | real payouts take days |
| Stand-in: time to settle | 2 s | – | long enough to see "pending" |
| Stand-in: event retries | 8, from 1 s, doubling to 10 s | – | – |
| `DEMO_ACCOUNT_SWITCHER`, `/api/demo/**` | on | off | – |
| Trace sampling | 100%; the rush 1% **[unchecked that services follow the caller's decision]** | 10% | Jaeger keeps traces in memory |

The same everywhere: every timeout above, first checks after 5 and 30 s, 12 h until a person looks, the 10-minute check.

## Ports and memory

All ports are bound to `127.0.0.1`. Published: the entry point and the infra ports.

| Slot | Port | Use |
|---|---|---|
| +00 | 31100 | gateway: UI, `/api`, `/webhooks/payments` |
| +01 … +03 | 31101–31103 | wallet-service, funding-service, notification-service (`bootRun` only) |
| +20 | 31120 | Postgres |
| +22 | 31122 | Kafka (host listener) |
| +30 / +31 | 31130 / 31131 | Jaeger UI / OTLP HTTP |
| +40 | 31140 | outside-world (stand-in; `bootRun` only) |
| +50 … +54 | 31150–31154 | management ports: gateway, wallet, funding, notification, outside-world |
| +90 | 31190 | Vite dev server |

| Container | `mem_limit` | JVM heap | Lesson measured (in use) |
|---|---|---|---|
| gateway (+ UI) | 448m | 192m | 192 MiB |
| wallet-service | 512m | 224m | 210 MiB |
| funding-service | 384m | 160m | 186 MiB |
| notification-service | 384m | 160m | 206 MiB |
| outside-world (stand-in) | 384m | 128m | 171 MiB (no database, no crowd) |
| postgres | 512m | – | 122 MiB |
| kafka | 768m | 384m | 389 MiB |
| jaeger | 384m | – | 48 MiB |
| **Total** | **3.8 GB of limits** | | **1.5 GiB; expect about 1.7 GiB [estimate]** |

Docker Desktop has 13.5 GB here, so it fits next to an IDE and the showcase dashboard.

## Deferred to the second pass

Nothing here was researched or decided; it is the list to start from.

- **A standby for failover, and whether a commit waits for it.** With asynchronous replication, a failover can lose a
  payment we confirmed (the Postgres module's episode 9b shows it). Waiting makes locks last longer, so measure again.
- Where the sign-in comes from, and the two database roles under the Postgres operator.
- Network rules: only funding-service talks to the network; who may call the wallet.
- Replica counts and connections; Kafka topics as resources; what Books and the failure journeys look like with two pods.
- `DEPLOYMENT.md`, SLOs, the runbook, the cost estimate, and QA there.

## Risks and build order

| # | Risk | Cheapest early check |
|---|---|---|
| 1 | **The posting code changes although the lesson proved it:** one lock statement, triggers at commit, two roles, keys per user | Port the contracts of episodes 2, 3, 4, 4b, 5 and 10 first, and run them against the new schema before anything else is built. Then 64 clients into one shop, sub-accounts against one row: the ratio should stay near the lesson's 2× |
| 2 | **The settling worker is new:** events only wake it, and it replaces the lesson's webhook handler and reconciler | funding-service alone with a fake network: an event during the payout call, two events at once, *paid* after *failed*, two workers on one row, a kill between each pair of steps |
| 3 | **Restart times.** J5, J6 and J7 allow 60 s for a service; Kafka's return after a SIGKILL was never timed | As soon as Compose runs: kill and start each one, and write down the seconds until ready and until the outbox is empty |
| 4 | **The rush** writes roughly 20,000 movements **[estimate]**, so the relay, notifications and Jaeger must keep up | One rush with `docker stats` running, and the time until the outbox is empty |

**Build order** (→ = waits for; ∥ = can run in parallel, by separate people in separate folders)
1. Skeleton (`settings.gradle.kts`, `.env.example`, Compose infra, `postgres/init.sh`). One person.
2. → Contracts in `contracts/`: the public API, postings, the event, the network's API with its faults, and the
   caller-token rule. One person; everything after this depends on it.
3. → ∥ `wallet-service/` (risk 1 first) ∥ `funding-service/` against a fake network (risk 2) ∥ `outside-world/` ∥
   `notification-service/` ∥ `gateway/` ∥ `ui/` with canned answers ∥ `qa/`, the journeys as specs.
4. → Compose with everything, `run.sh`, the end-to-end test, risks 3 and 4, memory measured.
5. → README and ORIGIN, then QA on Compose.

In step 3 nobody writes outside their own folder; a change to a contract goes through whoever owns step 2. Tests that
need Docker run one at a time.

## Scope options

Compared on this pass only: code, Compose and QA.

| | Leaves out | Saves | The product loses |
|---|---|---|---|
| **A. As planned** (recommended) | – | – | – |
| **B. No Kafka, no notification-service** (the smaller version) | two containers, one database, the outbox relay, the bell, J7 | 1.15 GB of limits, about 600 MiB in use; gaps 10 to 12 disappear | episode 6: proof that money doesn't wait for whoever listens. The activity list still tells people everything |
| **C. No crowd** | the rush and back-and-forth buttons; QA would send the load itself | a few hundred lines; hardly any memory | the concurrency can't be seen in the UI, and that is this app's main point |

If it must shrink, take **B**. Hookline already shows an outbox and Kafka in more depth. Don't take C.

## Open questions (as asked)

1. **What happens when the bank sends a payout back after it was paid?** (wrong or closed account)
   - *Recommended:* the money returns to the person's balance by itself, as a movement of its own, with a notification.
     The bank's word is clear, and waiting for a person leaves someone without their money.
   - Alternative: list it under *needs a person*, as the lesson does.
2. **Full version, or B (without Kafka and notification-service)?**
   - *Recommended:* the full version. It fits in memory, and J7 is the easiest journey to explain.
3. **May the operator correct the books by hand?**
   - *Recommended:* no. *Needs a person* is a list without buttons, and a stated limit. Correcting entries needs rules of
     its own (who may, up to how much, a second person), and Copperbell already shows reviewing a discrepancy.
   - Alternative: a "correct" movement with a reason and a second approver.

## Decisions (orchestrator, 2026-12-18, under the user's delegation)

Approved with the recommended answers: (1) a payout the bank sends back returns to the person's balance by itself, as a
movement of its own with a notification; (2) the full version, scope option A; (3) nobody corrects the books by hand.
An account switcher, not a sign-in, stated as a limit and a production blocker. First pass: code, Compose, QA on Compose.

## Kubernetes (second pass)

Planned, built and tried on 2027-01-01. `deploy/DEPLOYMENT.md` is the guide; this is what was decided and why. Copied from `scaling-reads/deploy` (order of checks, egress policies,
CA mount, connection sum) and `payment-system/deploy` (Strimzi, caller tokens, the stand-in).

**Scope.** The user, 2027-01-01: on k3d it is enough to show that the app can be deployed; intense resilience testing doesn't belong there, and the laptop hasn't the
resources. So on k3d: a fresh install with one pod of each service, J1, J2, J3, J4 and J8 in one run, the network policies, one upgrade and rollback, a clean uninstall. J5, J6 and J7 kill something:
on compose only, skipped on k3d with that reason (`qa/support/fixtures.ts`; no journey file changed). No helpers that kill or freeze on k3d.

### Decisions
| | Decided | Why |
|---|---|---|
| A. Postgres on k3d | One instance | As the other apps. Production must have a **synchronous** standby, or a failover forgets confirmed payments |
| B. Pods | One each on k3d; two or more in the production values | Two of anything were never run: DEPLOYMENT.md says so |
| C. Envoy's limits | No policy of our own | One gateway pod takes 300, Envoy lets 1,024 through. With four pods (1,200) it would matter: noted in `values-production.yaml` |
| D. Kafka | 4.4.0 through Strimzi, as in compose | Its open bug with transaction markers (KAFKA-20734) can't touch an app without transactions |
| E. Postgres' memory | 512 MiB, as in compose | No pairs of pods |
| Tests of two instances, rollouts under load, a stricter `audit()` | Dropped | Resilience tests, outside the scope |

### How it is built
- **Two charts,** `digital-wallet` (the app) and `digital-wallet-data` (Postgres, Kafka, policies, Secrets). No Valkey: the app has no cache.
- **Roles as in `postgres/init.sh`:** `wallet_owner` owns the database `wallet`; `wallet` gets `CONNECT` through `permissions.connect`, since CloudNativePG leaves it to the owner only, and its rights on tables from the
  migrations. `TEMPORARY` is taken from everybody. One `pg_hba` line per database, then `reject`.
- **Topics** are `KafkaTopic` resources, so `*_CREATE_TOPICS=false`. `k3d.sh down` deletes them before Kafka.
- **Readiness without the database** (health group `traffic`), every 5 s; `/api/system/health` still shows it.
- **Grace periods:** gateway 45 s, wallet- and notification-service 40 s, funding-service 60 s (worker 22 s, then requests 25 s, 5 s of `preStop`), stand-in 20 s.
- **The stand-in is `Recreate`:** a starting copy ends every unfinished run of the crowd.
- **The route's timeout is 30 s,** above the gateway's 25 s. No retries.
- **Connections:** per service (pods + 1 + leaving) × pool, and 20: 130 on k3d, 275 of 300 in production. The chart refuses more.
- **QA:** address, SQL and secrets go through kubectl with `QA_ENV=k3d` (`qa/support/cluster.ts`).

### What came out differently, and what was found
- **Kafka needs the Kubernetes API.** With its calls closed to itself and DNS, the broker didn't start: Strimzi 1.4's broker reads its certificates from Secrets. Its egress policy allows the API.
- **`max_connections` in production is 300,** not the 200 first planned: pods that are leaving keep their connections.
- **Kafka's memory limit is 1 GiB** (compose 768 MiB), as in the other apps on k3d.

### The two risks that were checked
| | Outcome |
|---|---|
| T3. Two roles under the operator: a grant before the role exists, or `wallet` can do more than in compose | The data chart alone, the migrations as `wallet_owner`: all refusals as in compose |
| T4. Envoy joins two `Idempotency-Key` headers into one valid key | It doesn't: two keys are refused with 400, `a,b` as one key is accepted (`qa/exploratory/keys.mjs`) |
