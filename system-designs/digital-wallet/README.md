# Digital wallet: a ledger that never loses a cent

A digital wallet holds money for its users. Four operations make it one:

- **Top up:** charge a card, and credit the wallet once the charge is confirmed.
- **Transfer:** send money to another user, instantly.
- **Cash out:** send money to a bank account.
- **Check a balance.**

The hard part isn't scale: a wallet the size of Venmo does a few hundred transactions a second at peak, which one
Postgres primary carries. The hard part is that money must never appear, vanish, or move twice:

- not when two requests race;
- not when a service crashes halfway;
- not when a reply is lost;
- not when the outside world (a card processor, a bank) answers late, twice, or never.

This design builds the wallet as four Spring Boot services and a gateway. Then it breaks the wallet on purpose,
one deep dive at a time, and fixes it.

**Requirements** (from the source, checked against primary sources below):

- Users top up from a card, send money to each other, cash out to a bank, and read their balance.
- Every movement of money is atomic (both sides or neither), idempotent (a retry never moves it twice) and auditable
  (an append-only, double-entry record).
- Consistency over availability: a wrong balance is worse than a refused request.
- Scale target: about 50 transactions per second on average, 500 at peak. Not reproduced on a laptop; the ratios are.

Out of scope, as in the source: fraud detection, loyalty points, several currencies.

## The services

```mermaid
flowchart LR
  C((client app)) --> GW[gateway :8700]
  GW -- /accounts, /transfers --> W[wallet-service]
  GW -- /top-ups, /cash-outs --> F[funding-service]
  GW -- /notifications --> N[notification-service]
  F -- postings, idempotent --> W
  F -- charges, payouts --> PN[[payment-network<br/>stand-in]]
  PN -- signed webhooks --> GW
  GW -- /webhooks/payments --> F
  W --- WDB[(pg: wallet<br/>+ shards 1-3, ep 12)]
  WDB -. streaming .-> R[(replica, ep 11)]
  W -. balance reads .-> R
  W -- outbox --> K[(Kafka: wallet.transactions)]
  K --> N
  F --- FDB[(pg: funding)]
  N --- NDB[(pg: notification)]
```

| Service | Owns (data) | Exposes | Calls (sync) / consumes (async) | Why it's a separate service |
|---|---|---|---|---|
| **gateway** | nothing | the public API | the three services | The one entry point: only public paths are routed; every `/internal/**` stays off the edge |
| **wallet-service** | accounts (users' and the wallet's own), transactions with their idempotency keys, the append-only ledger entries, the outbox | accounts, balances, transfers; `/internal` postings, freeze, the reconciliation report | nothing (Kafka through its outbox) | **It is the ledger.** Anything that moves money between two wallet accounts happens inside this one service and one database (one shard from episode 12). This is the source's main point: no distributed transaction for the core |
| **funding-service** | top-ups, payouts, the network's events | top-ups, cash-outs, the webhook endpoint | wallet-service, payment-network | The network is slow, sometimes down, answers late: none of that may hold a wallet thread or a ledger lock. It owns attempts and events; the wallet owns money. The source splits top-up and cash-out out for the same reason |
| **notification-service** | notifications | notifications | consumes `wallet.transactions` | Fire-and-forget: if it is down or slow, money still moves (episode 6) |
| payment-network *(stand-in)* | in memory: charges, payouts, events, faults | charges and payouts with idempotency keys, signed webhooks it retries; admin | the gateway's webhook route | The outside world: a card processor and bank rails, shaped like Stripe's API (`contracts/payment-network.md`) |

No services were merged: wallet and funding change for different reasons and share no data beyond what the calls
return.

### Data ownership and copies

There is one Postgres container, with a database and a user per service (`postgres/init.sql`), and each user may
connect only to its own database. wallet-service's user owns its database and episode 12's three shard databases.
That user may not `UPDATE` or `DELETE` a ledger entry: the migration revokes it.

| Copy | Of | Kept by | How | Stale by |
|---|---|---|---|---|
| Notifications | completed wallet transactions | notification-service | wallet's outbox (same transaction) → relay → Kafka `wallet.transactions` | relay interval (100 ms) + consumer lag; while notification-service is down, until it is back (nothing is lost) |
| Balances on the replica | wallet's database | Postgres streaming replication | WAL | replication lag; `replica-lsn` reads never see it (episode 11) |
| Funding's view of a top-up's credit | the wallet's TOP_UP transaction | funding-service | the posting's answer (status CREDITED) | none: it is written after the wallet answered |

### Calls

| From → to | Kind | Timeout | Retries |
|---|---|---|---|
| client → gateway → service | sync HTTP | gateway: 1 s connect, 10 s read | none (the client retries, with its Idempotency-Key) |
| funding → wallet `/internal/postings` | sync | 2 s | 3 tries, the same key every time (postings are idempotent) |
| funding → network `POST /v1/charges` | sync | 2 s | 3 tries; the key is episode 7b's question |
| funding → network `POST /v1/payouts` | sync | 2 s | none: no answer is an unknown outcome (episode 9), settled by webhook or reconciler |
| funding → network lookups (reconciler) | sync | 2 s | next reconciler run |
| network → gateway → funding (webhooks) | async push | 2 s | backoff, doubling (Stripe retries for three days) |
| wallet → notification (episode 6's `inline` only) | sync, inside the transfer | 2 s | none |

## Episodes

| # | Episode | Services | Options (❌ = broken on purpose) | Status |
|---|---|---|---|---|
| 1 | Baseline: top up, transfer, cash out | all | none | ✅ |
| 2 | One transaction, two entries | wallet | `wallet.posting`: `two-commits` ❌ \| `one-transaction` | ✅ |
| 3 | Spending the same money twice | wallet | `wallet.locking`: `none` ❌ \| `for-update` | ✅ |
| 4 | Lock order and deadlocks | wallet | `wallet.lock-order`: `request` ❌ \| `sorted` | ✅ |
| 4b | The source's isolation level | wallet | `wallet.isolation`: `repeatable-read` ❌ \| `read-committed` | ✅ |
| 5 | Idempotent transfers | wallet | `wallet.idempotency`: `none` ❌ \| `check-first` ❌ \| `unique-key` | ✅ |
| 6 | Notifications off the money path | wallet, notification | `wallet.notifications`: `inline` ❌ \| `outbox` | ✅ |
| 7 | Money in only on confirmation | funding | `funding.credit`: `on-accept` ❌ \| `on-webhook` | ✅ |
| 7b | A lost reply, then a retry | funding | `funding.network-key`: `per-attempt` ❌ \| `per-top-up` | ✅ |
| 8 | Duplicate webhooks | funding | `funding.webhooks`: `naive` ❌ \| `event-id` ❌ \| `charge-id` | ✅ |
| 8b | The webhook that never came | funding | `funding.reconcile`: `off` ❌ \| `poll` | ✅ |
| 9 | Cash-out as a saga | funding, wallet | `funding.cash-out`: `payout-first` ❌ \| `compensate-on-timeout` ❌ \| `settle-unknown` | ✅ |
| 10 | Hot accounts | wallet | `wallet.hot-accounts`: `locked` ❌ \| `sub-accounts` \| `async-balance` | ✅ |
| 11 | Balances from a replica | wallet (+ replica) | `wallet.balance-reads`: `primary` \| `replica` ❌ \| `replica-lsn` | ✅ |
| 12 | Capstone: sharding by user | wallet (4 shards) | `wallet.cross-shard`: `two-commits` ❌ \| `two-phase` ❌ \| `saga` | ✅ |

### What each episode shows

**1. Baseline.** Alice tops up 100.00 with a card. funding-service asks the network to charge it. The network
answers "processing", and a few hundred milliseconds later sends a signed `charge.succeeded` webhook. Only then does
funding-service post a TOP_UP to the wallet. She sends Bob 30.00, and Bob cashes out 20.00:
1. funding-service holds the money in the wallet (`sys:in-transit`);
2. the network pays it;
3. its `payout.paid` webhook settles the hold into `sys:paid-out`.

Every movement is a row in `transactions` and two `ledger_entries`, a debit and a credit, that sum to zero. The
cached `accounts.balance` moves in the same database transaction. The contract ends the way every contract does:
- the ledger adds up (wallet-service's reconciliation report: every transaction sums to zero, every cached balance
  equals the sum of its entries, all balances sum to zero);
- the ledger agrees with the network: what the wallet credited for top-ups is what the network charged, and what it
  paid out is what the network paid out.

**2. One transaction, two entries.** `two-commits` takes the money from Alice in one transaction and gives it to Bob
in a second. The test seam "crashes" between the two commits. Alice has lost 20.00, Bob has nothing, and the ledger
holds a transaction whose entries no longer sum to zero. The reconciliation report finds it, but nothing can fix it
automatically. `one-transaction` has no "between": the debit, the credit and both balance updates commit together or
not at all.

**3. Spending the same money twice.** `none` reads the balance, checks it, and writes the new balance back. Two
transfers of Alice's whole 50.00 are held together just after their balance check (a gate; a double tap does it by
chance): both pass, both write, and 100.00 leaves a 50.00 account. A burst of twenty 10.00 transfers from 50.00 lets
all twenty through. The cached balance says 0, the ledger says −150.00. The `CHECK (balance >= 0)` constraint doesn't
help: every write wrote a plausible positive number. `for-update` locks the payer's row with `SELECT … FOR UPDATE`
before checking. The second transfer waits, reads the balance the first left, and is refused.

**4. Lock order.** A pays B while B pays A, each holding its first lock when the other asks for it. With `request`
order (payer first), each waits for the other. Postgres detects the cycle after `deadlock_timeout` (1 s) and aborts
one transfer with `40P01`. The source says they would "wait forever"; Postgres doesn't let them, but the victim's
user gets an error and waited a second for it. With `sorted` order (account id), both queue for the same row first,
and no cycle can form.

**4b. The source's isolation level.** The source's transfer runs at `REPEATABLE READ` with `SELECT … FOR UPDATE`, and
says pessimistic locking serialises the writers. In Postgres it doesn't at that level. Ten payers pay one payee, every
transaction started before any commits. The first commits; the other nine find the payee's row changed since their
snapshot and are rolled back with `could not serialize access due to concurrent update` (40001). The PostgreSQL docs
(13.2.2) say a repeatable-read transaction can't lock a row changed after it began. At `read-committed` the same
`FOR UPDATE` waits and then locks the newest version of the row (13.2.1, whose own example is a bank transfer):
all ten go through. Repeatable read plus a retry loop would also work; the contract asks for no retries, because the
source claims none are needed.

**5. Idempotent transfers.** A client whose reply was lost sends the same request with the same `Idempotency-Key`.
- `none` ignores the key: the retry is a second transfer.
- `check-first` is the source's code: look the key up, then insert it.
  - A retry after the first committed is answered correctly.
  - Five copies arriving together all find nothing, all go ahead, and four `INSERT`s fail on the unique index
    (23505): four 500s for a transfer that succeeded.
  - A key reused for a different amount gets the first transfer's answer.
- `unique-key` claims the key first, with `INSERT … ON CONFLICT (idempotency_key) DO NOTHING`. The copies wait on the
  unique index until the original commits, then read its row and answer with it (200, `Idempotent-Replayed: true`).
  A different request with the same key gets a 422, as Stripe does it. The claim is the transfer's own row, so a
  transfer that fails (insufficient funds) releases its key, and a retry runs it again.

**6. Notifications off the money path.** `inline` calls notification-service inside the transfer's transaction, so a
transfer is never completed without its notification. With notification-service stopped, every transfer fails (503).
With it slow (a notification held at the seam), the transfer holds its account rows locked while it waits, and the
next transfer into the same account waits behind it: one session waiting on a lock. `outbox` writes the notice to an
outbox row in the transfer's transaction. A relay takes it to Kafka, and notification-service stores one
notification per transaction and account: Kafka delivers at least once, and the primary key absorbs repeats.
- Transfers complete while notification-service is down, and every one is notified once it is back.
- A slow notification holds up nothing.

**7. Money in only on confirmation.** The network accepts a charge ("processing") and declines it a moment later:
the card's bank said no. `on-accept` credited the wallet when the charge was accepted: 50.00 the network never
collected. The wallet's top-ups and the network's charges no longer agree. `on-webhook` credits on
`charge.succeeded` only.

**7b. A lost reply, then a retry.** The network charges the card, and its reply arrives after funding-service has
given up (2 s). funding-service retries. With `per-attempt` keys, every try is a new charge: the card is charged
twice and the wallet credited once. With `per-top-up`, the top-up's id is the network's key, and every retry is
answered with the first charge. The second test is the source's "2 AM trap": funding-service crashes after the network
answered and before it recorded the answer, and the client retries with its own key. funding-service finds the top-up
still PENDING with no charge, and resumes it. The trap the source describes can't happen in its own transfer (the key
and the work commit together); it is real wherever a call leaves the database, as here.

**8. Duplicate webhooks.** Webhooks arrive at least once.
- `naive` credits on every delivery: a redelivered event credits twice.
- `event-id` is the source's advice: remember event ids, and use the event's id as the credit's key. That catches the
  redelivery. But Stripe's docs say that sometimes one change is sent as two separate events, with two ids; the
  stand-in does that, and the wallet is credited twice.
- `charge-id` keys the credit by the thing it pays for (`top-up:<id>`). It is the same key every path that credits a
  top-up uses (the webhook, the reconciler, episode 7's on-accept): one credit, however many events, ids or paths.

**8b. The webhook that never came.** The network charges the card and never says so. With `off`, the top-up stays
PENDING forever: charged, never credited. With `poll`, the reconciler looks up every top-up still PENDING after a
while (1 s in the tests, 30 s in compose) by its reference, and credits it the way the webhook would have. When the
held-back webhook finally arrives, it credits nothing more: same key.

**9. Cash-out as a saga.** A cash-out has three steps, each a wallet posting under its own key: hold the money
(`sys:in-transit`), pay it out (the network), then settle (`sys:paid-out`) or reverse (the money goes back to the
user: the compensating step). The contract checks one thing per user: what they hold plus what the network paid out
to them is what they put in.
- `payout-first` pays out first and holds after. Between the two the user spends the money (a P2P transfer, while the
  seam holds the cash-out), the hold fails for lack of funds, and the bank has paid out money the user no longer has.
  The source's rule: debit first, the side of the risk you control.
- `compensate-on-timeout` holds first, but treats a payout call with no answer as a failure and gives the money back.
  The network had paid it: the user has the money twice, and the payout ends as a DISCREPANCY.
- `settle-unknown` treats no answer as unknown: the money stays held until the network's webhook (or the
  reconciler's lookup) says paid or failed. The wallet also refuses to settle a reversed payout or reverse a settled
  one: a partial unique index on the payout's reference.

Two things hold for every option. The flow's own status writes move a payout only from the state it expects, so a
webhook's PAID or FAILED is never overwritten by a late SENT or UNKNOWN. And a cash-out interrupted before it
reached the network (REQUESTED or HELD) is finished by the client's retry with its key, or by the reconciler: every
step is a posting or a call under the payout's own keys, so running the flow again does each step once.

**10. Hot accounts.** A merchant everyone pays: eight customers pay at once, each transfer held once it has all its
locks.
- `locked`: one transfer holds the merchant's row, seven wait for it (`pg_stat_activity`, `wait_event_type = 'Lock'`).
- `sub-accounts` (the source's fix): the merchant has eight sub-accounts; a credit goes to the next one in turn, so
  eight transfers lock eight rows. A debit that must not overdraw the merchant locks them all and takes what it
  needs from them.
- `async-balance` (Modern Treasury's fix, from how they run their ledger): lock only where a balance is checked.
  - A credit to the merchant is written to the ledger now and queued in `pending_postings`.
  - `BalanceApplier` adds the queue to the cached balance in batches, one `DELETE … RETURNING` feeding one `UPDATE`.
  - Nobody locks the merchant's row. The balance lags by one batch, and the pending part isn't spendable until
    applied.

The wallet's own `sys:funding` account (every top-up) is hot too, and goes through the same option.

**11. Balances from a replica.** Balance reads move to a streaming replica. The test pauses the replica's replay (as
when it lags), sends a transfer, and reads the payer's balance.
- `replica` shows the balance from before the transfer.
- `replica-lsn`: every write answers with the primary's WAL position (`Wallet-Read-After`). A read that sends it back
  waits up to 200 ms for the replica to replay that far (`pg_last_wal_replay_lsn()`), and reads the primary if it
  hasn't. Reads with no token, or with one already replayed, stay on the replica: the offload is kept.
- `primary` is the baseline.

**12. Capstone: sharding by user.** The ledger is split over four databases, and a user's accounts live on the shard
their id hashes to. The account id carries the shard (`acc_<shard>_…`), so a request is routed without a lookup. Each
shard keeps its own books balanced through what it owes the others: the payer's shard credits `sys:due-to:<n>`, the
payee's shard debits `sys:due-from:<m>`. Across both, those two cancel out once the transfer has arrived.
- `two-commits` repeats episode 2 across databases: a crash between the shards' commits loses the money for good,
  and so does a payee's shard that refuses (a frozen account).
- `two-phase` uses Postgres's own two-phase commit. Both shards do their side and `PREPARE TRANSACTION`, the
  coordinator logs its decision, then `COMMIT PREPARED` on both. No money is lost. But a prepared transaction keeps
  its row locks until it is finished. When the coordinator dies after the prepares, the payer's account stays locked
  until it comes back (`TwoPhaseRecovery` at startup, which finishes only its own instance's transactions, by the
  `wallet.instance-id` in their names), and the payer's next transfer fails on its 3 s lock timeout. A failure
  before the decision is logged rolls back whatever had prepared.
  The [PostgreSQL docs](https://www.postgresql.org/docs/18/sql-prepare-transaction.html) warn about exactly this. It
  is what the source means by calling 2PC a nightmare.
- `saga` does two local transactions.
  1. On the payer's shard: debit, credit `due-to`, and record the transfer as DEBITED.
  2. On the payee's shard, delivered at once and by a poller until done: debit `due-from`, credit the payee. It
     happens at most once, by the transfer's id.

  If the payee's shard refuses, the compensating step gives the money back, even to a payer frozen meanwhile (a
  refund isn't new money coming in). A crash between the steps only delays
  step 2, and nothing is locked meanwhile. The payer sees the debit at once; the payee sees the credit one delivery
  later.

A transfer within one shard stays one local transaction.

## Contracts

All in `system-tests`, one abstract contract per episode and one subclass per option. Each starts the whole system
(five Spring contexts) on Testcontainers Postgres and Kafka. The ❌ subclasses are tagged `known-broken`.

| Episode | Contract | Known-broken (and why it fails) |
|---|---|---|
| 1 | `BaselineTest` | none |
| 2 | `PostingContract` | `TwoCommitsTest`: alice + bob = 3,000 of 5,000 |
| 3 | `LockingContract` | `NoLockTest`: 2 of 2 whole-balance transfers through; 20 of 20 in the burst |
| 4 | `LockOrderContract` | `RequestOrderTest`: one transfer refused with 40P01 |
| 4b | `IsolationContract` | `RepeatableReadTest`: 9 of 10 refused with 40001 |
| 5 | `IdempotencyContract` | `NoIdempotencyTest` (all three tests), `CheckFirstTest` (23505 500s; a reused key replayed) |
| 6 | `NotificationsContract` | `InlineNotifyTest`: 503 ×3 while down; 1 session waiting on a lock while slow |
| 7 | `TopUpCreditContract` | `CreditOnAcceptTest`: 5,000 credited for a declined charge |
| 7b | `NetworkKeyContract` | `PerAttemptKeyTest`: the network charged 10,000 for 5,000 |
| 8 | `WebhookDedupeContract` | `NaiveWebhooksTest` (both), `EventIdDedupeTest` (two events: credited 10,000) |
| 8b | `ReconcileContract` | `NoReconcileTest`: PENDING after 10 s |
| 9 | `CashOutContract` | `PayoutFirstTest` (user + friend + paid out = 10,000 of 5,000), `CompensateOnTimeoutTest` (balance 5,000 + paid out 2,000) |
| 10 | `HotAccountContract` | `LockedHotAccountTest`: 7 payments waiting for a row lock while 1 held its own |
| 11 | `BalanceReadsContract` | `ReplicaReadsTest`: the payer sees 5,000 right after paying 1,000 |
| 12 | `CrossShardContract` | `CrossShardTwoCommitsTest` (3,000 of 5,000; a refused transfer not given back), `TwoPhaseCommitTest` (the payer's next transfer: 503, 55P03 lock timeout) |

Races are built, not waited for: `Seams` (one object handed to wallet-, funding- and notification-service) holds
requests at named points (a gate, a hold) or "crashes" one there. A test seam is the only way a race happens in the
tests.

## Claims checked against primary sources

| Source says | Primary source says | What this design does |
|---|---|---|
| The transfer runs at `REPEATABLE READ` with `SELECT … FOR UPDATE`, and pessimistic locking serialises writers | At repeatable read, locking a row a concurrent transaction changed and committed raises `could not serialize access due to concurrent update`, and the transaction must be retried ([PostgreSQL 18, 13.2.2](https://www.postgresql.org/docs/18/transaction-iso.html)); read committed waits and locks the newest version (13.2.1) | Episode 4b runs it as written and counts the 40001s; the fix is read committed |
| Deadlocked transfers wait for each other forever | Postgres detects deadlocks after `deadlock_timeout` (1 s by default) and aborts one transaction ([13.3.4](https://www.postgresql.org/docs/18/explicit-locking.html)) | Episode 4: the victim gets a 503 with 40P01 |
| A concurrent request with the same key hits the unique constraint and gets the same response | The second insert waits on the index, then fails with 23505, and its transaction is aborted; Stripe treats a request that clashes with one still running as a retryable conflict and refuses a reused key with different parameters ([Stripe](https://docs.stripe.com/api/idempotent_requests)) | Episode 5: `check-first` gives 500s; `unique-key` (`ON CONFLICT DO NOTHING`) answers with the original, and refuses a different request (422) |
| Deduplicate webhooks by the gateway's event id | Duplicates happen and order isn't guaranteed; sometimes one change produces two Event objects, so also deduplicate by the object's id and the event type ([Stripe webhooks](https://docs.stripe.com/webhooks)) | Episode 8: `event-id` ❌, `charge-id` |
| The idempotency trap: a crash after the key is saved but before the work is done | In the source's transfer the key and the work commit together; the trap is real across a call that leaves the database. Stripe stores the first response even if it is a 500 | Episode 7b puts the trap on the top-up's charge |
| Hot account: split the balance into sub-accounts | Modern Treasury, who run ledgers: lock only accounts whose balance is checked; write a hot account's entries asynchronously and apply them in batches ([docs](https://docs.moderntreasury.com/docs/handling-concurrency), [engineering post](https://moderntreasury.com/journal/behind-the-scenes-how-we-built-ledgers-for-high-throughput)) | Episode 10 builds both |
| Never update a balance; its code updates the cached balance | Both, once separated: entries are append-only, and the balance is a cache of their sum kept in the same transaction (Modern Treasury's balance caches) | The service's own user can't `UPDATE`/`DELETE` an entry; `LedgerCheck` compares cache and entries |
| 2PC is a distributed-locks nightmare | A prepared transaction keeps its locks until committed or rolled back; leaving one prepared holds them indefinitely ([PREPARE TRANSACTION](https://www.postgresql.org/docs/18/sql-prepare-transaction.html)) | Episode 12's `two-phase`: no money lost, payer locked out while the coordinator is down |

## Running it

```bash
# Infra only (Postgres 5458, Kafka 9100, Jaeger UI 16689 / OTLP 4321), then any service from the IDE or bootRun
# (each one's docker-compose support starts this project if needed):
docker compose -f system-designs/digital-wallet/compose.yaml up -d
./gradlew :system-designs:digital-wallet:wallet-service:bootRun

# The whole system: images first, then the app profile (gateway on 8700, the network's admin API on 8704).
./gradlew -p system-designs/digital-wallet bootBuildImage
docker compose -f system-designs/digital-wallet/compose.yaml --profile app up -d

# Episode 11's replica: add the replica profile and point balance reads at it.
WALLET_BALANCE_READS=replica-lsn docker compose -f system-designs/digital-wallet/compose.yaml --profile app --profile replica up -d

# An episode's options, per run (compose.yaml): WALLET_POSTING, WALLET_LOCKING, WALLET_LOCK_ORDER, WALLET_ISOLATION,
# WALLET_IDEMPOTENCY, WALLET_NOTIFICATIONS, WALLET_HOT_ACCOUNTS, WALLET_BALANCE_READS, WALLET_CROSS_SHARD,
# WALLET_SHARDS, FUNDING_CREDIT, FUNDING_NETWORK_KEY, FUNDING_WEBHOOKS, FUNDING_RECONCILE, FUNDING_CASH_OUT, e.g.
WALLET_HOT_ACCOUNTS=locked docker compose -f system-designs/digital-wallet/compose.yaml --profile app up -d wallet-service

# A walk through the main flow:
curl -X POST localhost:8700/accounts -H 'Content-Type: application/json' -d '{"userId":"alice"}'
curl -X POST localhost:8700/top-ups -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
     -d '{"accountId":"<alice>","amount":10000,"card":"4242424242424242"}'
curl -X POST localhost:8700/transfers -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
     -d '{"from":"<alice>","to":"<bob>","amount":3000}'
# The network's faults: lose the next reply, drop the next webhook, ... (contracts/payment-network.md)
curl -X POST localhost:8704/admin/faults -H 'Content-Type: application/json' -d '{"lostReplies": 1}'

# Contracts:
./gradlew -p system-designs/digital-wallet build                           # every passing option
./gradlew :system-designs:digital-wallet:system-tests:knownBroken          # watch the ❌ options fail
```

## Memory budget

`docker stats` with the whole system up (`--profile app`), after the smoke walk-through above, on an Apple Silicon
MacBook Pro (Docker Desktop):

| Container | `mem_limit` | JVM | Used |
|---|---|---|---:|
| gateway | 384m | `-Xmx160m` | 192 MiB |
| wallet-service | 448m | `-Xmx224m` | 210 MiB |
| funding-service | 384m | `-Xmx160m` | 186 MiB |
| notification-service | 384m | `-Xmx160m` | 206 MiB |
| payment-network (stand-in) | 320m | `-Xmx128m` | 171 MiB |
| postgres | 512m | none | 122 MiB |
| kafka | 768m | `-Xmx384m` | 389 MiB |
| jaeger | 512m | none | 48 MiB |
| postgres-replica (profile `replica`) | 256m | none | not running |
| **Total** | **4.0 GB of limits** | | **1.5 GiB** |

## A trace

In Jaeger (localhost:16689), a transfer is one trace across three services:
1. the gateway's `POST /transfers`;
2. wallet-service's `POST /transfers`;
3. the `outbox relay` span, which continues the trace from the outbox row's stored `traceparent`;
4. `wallet.transactions send`;
5. notification-service's `wallet.transactions process`.

A top-up is two traces:
- **the request:** gateway → funding-service → `POST /v1/charges` at the network;
- **the outcome, started by the network's settlement:** payment-network's webhook POST → gateway →
  funding-service's `/webhooks/payments` → wallet-service's `/internal/postings` → the outbox relay → Kafka →
  notification-service. That is five services in one trace.

They are linked by the top-up's id, not by trace context: a real processor doesn't carry ours.

## Results

Measured with `load-tests/digital-wallet/measure.sh` on an Apple M1 Pro (10 cores, 32 GiB), Docker Desktop, the
whole system in compose. Constraints on purpose: wallet-service has **one CPU** and a pool of **20 connections**, and
a lock wait gives up after 3 s (`lock_timeout`). k6 runs a closed model: each client sends a transfer of one cent
through the gateway and waits for the answer; 15 s per row. Refusals are counted by what the wallet answered: the SQL
state of a 503, or `no conn` (no pool connection free within 2 s). Laptop numbers: read the ratios and where the
curves bend, not the absolute rates.

### Hot accounts (episode 10): 64 customers pay one merchant

| option | clients | transfers/s | p50 ms | p99 ms | refused |
|---|---:|---:|---:|---:|---:|
| locked ❌ | 1 | 130 | 6.6 | 26.9 | 0 |
| locked ❌ | 4 | 402 | 8.0 | 52.2 | 0 |
| locked ❌ | 16 | 593 | 29.1 | 78.0 | 0 |
| locked ❌ | 64 | 604 | 106.1 | 220.3 | 0 |
| sub-accounts | 1 | 160 | 5.1 | 33.3 | 0 |
| sub-accounts | 4 | 654 | 4.8 | 43.3 | 0 |
| sub-accounts | 16 | 1,350 | 9.3 | 60.8 | 0 |
| sub-accounts | 64 | 1,213 | 48.9 | 120.1 | 0 |
| async-balance | 1 | 116 | 5.6 | 65.7 | 0 |
| async-balance | 4 | 592 | 5.1 | 45.1 | 0 |
| async-balance | 16 | 1,173 | 10.4 | 62.9 | 0 |
| async-balance | 64 | 1,400 | 40.7 | 124.6 | 0 |

`locked` levels off at about 600 transfers/s from 16 clients on, and its p50 grows with the queue (29 → 106 ms).
One transfer at a time holds the merchant's row, from its lock to its commit, so throughput is at most 1 / (hold
time): 600/s means each one holds it about 1.7 ms. Both fixes never lock the merchant's row, and run up to the next
limit, wallet-service's one CPU: 2.0-2.3× `locked`'s ceiling, with a p99 about half of `locked`'s at 64 clients.
None of the three refused a transfer. At this scale the hot row costs latency and a throughput ceiling, not errors;
the contract's count (seven of eight payments waiting on one row) is the same queue seen from inside Postgres.

### Isolation (episode 4b): 64 payers pay one ordinary account

| option | clients | transfers/s | p50 ms | p99 ms | 40001 |
|---|---:|---:|---:|---:|---:|
| repeatable-read ❌ | 1 | 148 | 5.3 | 40.8 | 0 |
| repeatable-read ❌ | 4 | 125 | 6.3 | 48.8 | 5,024 |
| repeatable-read ❌ | 16 | 105 | 9.7 | 58.7 | 17,216 |
| repeatable-read ❌ | 64 | 84 | 37.2 | 83.4 | 22,357 |
| read-committed | 1 | 128 | 6.1 | 45.1 | 0 |
| read-committed | 4 | 438 | 7.3 | 52.9 | 0 |
| read-committed | 16 | 546 | 30.3 | 87.1 | 0 |
| read-committed | 64 | 567 | 109.5 | 249.7 | 0 |

The source's `REPEATABLE READ` + `FOR UPDATE` gets *slower* as clients are added: with 4 clients, 5,024 transfers
were refused (40001) against 1,875 that went through; with 64, 22,357 against 1,260. Every refused one is work done
and rolled back, so a retry loop would add load exactly when the account is busiest. At read committed the same
transfers queue on the payee's row and go through (567/s at 64 clients, the same one-row ceiling as `locked` above).

### Deadlocks (episode 4): transfers back and forth among four accounts

| option | clients | transfers/s | p50 ms | p99 ms | 40P01 | 55P03 | no conn |
|---|---:|---:|---:|---:|---:|---:|---:|
| request ❌ | 1 | 148 | 5.1 | 42.2 | 0 | 0 | 0 |
| request ❌ | 4 | 20 | 9.5 | 2,015 | 15 | 0 | 0 |
| request ❌ | 16 | 1 | 3,030 | 7,008 | 44 | 19 | 0 |
| request ❌ | 64 | 1 | 2,018 | 8,038 | 46 | 48 | 260 |
| sorted | 1 | 143 | 5.2 | 42.4 | 0 | 0 | 0 |
| sorted | 4 | 418 | 7.0 | 55.4 | 0 | 0 | 0 |
| sorted | 16 | 627 | 10.7 | 106.0 | 0 | 0 | 0 |
| sorted | 64 | 694 | 74.8 | 193.1 | 0 | 0 | 0 |

With four accounts, payer-first locking deadlocks almost at once. Each deadlock holds its transactions for the 1 s
`deadlock_timeout` before Postgres picks a victim, and everyone queued behind those rows waits too. From 4 clients on
the system mostly waits: 20 transfers/s, then 1/s, with lock waits past 3 s (55P03). At 64 clients the 20 pool
connections are all held by waiting transactions, and 260 requests can't get a connection within 2 s. Sorted locking
does the same work at 418-694 transfers/s with no refusals. The contract shows one deadlock; the sweep shows what
deadlocks do to everyone else.

## Known limits

- No authentication: anyone who can reach the gateway can move anyone's money. The api-design module (episodes 8-9)
  and payment-system (episode 2) build that; it isn't this design's lesson.
- One currency, integer cents, a single sign convention for every account (a credit adds). A real ledger tracks
  normal balances (debit-normal assets, credit-normal liabilities).
- The webhook handler does its work before answering (Stripe recommends answering at once and queueing the work);
  a slow wallet makes the network retry, which the dedupe absorbs.
- funding-service's reconciler finds a top-up the network never heard of, and leaves it PENDING for the client's
  retry; nothing expires it. It takes open rows least recently looked at first, so such rows don't block the rest.
- notification-service retries a notice it can't store (its database down) in place, with backoff, until it can:
  the partition waits behind it.
- Every service's JDBC connections have a 30 s socket timeout (`socketTimeout`); replica reads, a 1 s statement
  timeout and a primary fallback.
- Episode 12's shards live on one Postgres server: the lesson is the transaction boundary, not the hardware. Episode
  11's replica reads are tested with one shard (the code opens one replica pool per shard's database).
- Hot accounts are marked at creation (`"hot": true`); nothing detects one.

## Built in more depth in

| Idea | Module |
|---|---|
| Row locks, optimistic vs pessimistic, deadlocks, write skew | [engineering-patterns/contention](../../engineering-patterns/contention) |
| Isolation levels, `FOR UPDATE`, replicas and LSN checks, synchronous replication | [key-technologies/postgres](../../key-technologies/postgres) (episodes 6-9) |
| Idempotency keys on an API | [core-concepts/api-design](../../core-concepts/api-design) (episode 6), [payment-system](../payment-system) (episode 4) |
| Outbox, sagas, compensation | [engineering-patterns/multi-step-processes](../../engineering-patterns/multi-step-processes) |
| Webhook delivery and receivers | [system-designs/webhooks](../webhooks) |
| A slow network call inside a transaction; timeouts with unknown outcomes; settlement files | [system-designs/payment-system](../payment-system) (episodes 5, 7, 8) |
| A double-entry ledger built from a change stream | [system-designs/payment-system](../payment-system) (episode 10) |
| Hot keys and splitting a hot write | [engineering-patterns/scaling-writes](../../engineering-patterns/scaling-writes) (hot-split), [key-technologies/dynamodb](../../key-technologies/dynamodb) (sharded counter) |
| Placing data on shards, resharding | [engineering-patterns/scaling-writes](../../engineering-patterns/scaling-writes), [core-concepts/data-modeling](../../core-concepts/data-modeling) (episode 6) |

## Further reading

- SpaceComplexity, [Design a Digital Wallet: The System Design Interview Walkthrough](https://spacecomplexity.ai/blog/digital-wallet-system-design-interview):
  the design this module builds and tests.
- Modern Treasury, Accounting for Developers, [part I](https://www.moderntreasury.com/journal/accounting-for-developers-part-i)
  and [part II: ledgering](https://www.moderntreasury.com/journal/accounting-for-developers-part-ii),
  [Design a Ledger for Concurrency](https://docs.moderntreasury.com/docs/handling-concurrency) and
  [How We Built Ledgers for High Throughput](https://moderntreasury.com/journal/behind-the-scenes-how-we-built-ledgers-for-high-throughput).
- Stripe, [Idempotent requests](https://docs.stripe.com/api/idempotent_requests) and
  [Receive Stripe events in your webhook endpoint](https://docs.stripe.com/webhooks).
- PostgreSQL 18, [Transaction Isolation](https://www.postgresql.org/docs/18/transaction-iso.html),
  [Explicit Locking](https://www.postgresql.org/docs/18/explicit-locking.html),
  [PREPARE TRANSACTION](https://www.postgresql.org/docs/18/sql-prepare-transaction.html).
- Chris Richardson, [Saga pattern](https://microservices.io/patterns/data/saga.html).
