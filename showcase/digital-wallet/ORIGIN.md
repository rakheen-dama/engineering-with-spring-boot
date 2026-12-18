# Origin

**Source:** [`system-designs/digital-wallet`](../../system-designs/digital-wallet/README.md), last changed in commit
`e5e5035`, read at `e45821e`. Planned and approved on 2026-12-18 ([PLAN.md](PLAN.md), with the decisions at its end).

The code started from the lesson's services and was reshaped. It does not depend on lesson code.

## The scenario these choices assume

One country and one currency, tens of movements per second with peaks of a few hundred, one Postgres primary, and a payment
network that is slow and sometimes silent. A refused payment is better than a wrong balance.

## Choices kept

| Concern | Kept | From the lesson | Switch to … if |
|---|---|---|---|
| Moving money | one database transaction: the key, the locks, the check, the entries, the balances, the outgoing event. The database refuses a movement that doesn't add up | ep 2, `OneTransactionTest` | accounts in several databases: the saga of ep 12 |
| Two spends of the same money | lock the rows, then check | ep 3, `ForUpdateTest` | – |
| Two people paying each other | every row locked by one statement, in account order | ep 4, `SortedOrderTest`; measured at 64 clients: 694/s, against 1/s with 46 deadlocks | – |
| Isolation level | read committed | ep 4b, `ReadCommittedTest`; 567/s, against 84/s with 22,357 refusals | – |
| The same request twice | the key is claimed in the same transaction; it is required, and belongs to the person who sent it | ep 5, `UniqueKeyTest` | – |
| An account everyone pays | eight sub-accounts for shops and the wallet's own accounts | ep 10, `SubAccountsTest`; measured at 16 clients: 1,350/s against 593 | shops that spend all day while being paid: `async-balance`, locking with `FOR NO KEY UPDATE` |
| Telling people | outbox → Kafka → notification-service | ep 6, `OutboxNotifyTest` | nobody else needs the events: a table and a poller, without Kafka |
| When a top-up counts | once the network says the charge succeeded | ep 7, `CreditOnWebhookTest` | instant credit as a paid risk: a limit per person, and an account that may go negative |
| A lost answer to a charge | the top-up's id is the network's key, on every try, for 12 h at most | ep 7b, `PerTopUpKeyTest` | – |
| Repeated events | one credit per top-up. An event only says "look now"; what we book is what the network answers when asked | ep 8, `ChargeIdDedupeTest` | the network limits reads: book from the event's content, as the lesson does |
| Events that never come | poll, with a growing wait, in the same worker | ep 8b, `PollReconcileTest` | – |
| A cash-out with no answer | hold the money, ask the bank, give it back only on a clear no | ep 9, `SettleUnknownTest` | – |
| Balance reads | the primary | ep 11 | balance reads take a real share of the primary's CPU: `ReplicaLsnTest`'s "read after" token |
| Size of the ledger | one database | ep 12, the capstone | sustained writes pass about half of what one primary is measured to carry, after a bigger machine and partitioned entries: shards and the saga |

The measurements are the lesson's; its README has their setup. This app's own are in
[contracts/README.md](contracts/README.md#risk-checks) and [README.md](README.md).

## Dropped

- Every ❌ option: two commits, no lock, request order, repeatable read, check first, no key, notifying inside the request,
  the locked hot account, crediting on accept, a key per attempt, naive and event-id deduplication, paying out first,
  giving back on a timeout, replica reads, two-phase commit.
- Good code this product doesn't need: the asynchronous balance, the sharding saga and its tables, the replica, account
  freezing.
- The option properties, the interfaces left with one implementation, and every test seam. QA kills containers and uses the
  stand-in's fault controls instead.

## Gaps in the lesson's code, closed here

Each has a test that failed first. PLAN.md explains them.

1. A transfer worked without an idempotency key. The key is required.
2. All keys shared one namespace, so somebody's `top-up:<id>` could block their own credit for good. A key belongs to
   whoever sent it.
3. A top-up to an account that doesn't exist charged the card. The account comes from who is calling, before the charge.
4. "Try again" for a cash-out that then happened twice. The answer is 202 and it finishes by itself.
5. A clear refusal by the network counted as no answer. It ends the request, and the money goes back.
6. A payout returned after it was paid left the money gone. It is booked back by itself.
7. The books were compared with the network only in tests. Books does it every 10 minutes and on request.
8. Full card and bank numbers were stored. Only the network's token and four digits are.
9. The waiting times didn't fit inside each other. Now each layer waits longer than the one inside it.
10. A Kafka outage held the relay's transaction open for a minute. It gives up after seconds, and asks Kafka first.
11. An unreadable event stopped its partition for ever. It goes to a dead-letter topic.
12. Nobody was told that their cash-out was paid, or when. Events name the person and the time.
13. Anybody inside the network could create money. Every call needs a caller token, and each opens only its own paths.
14. The wallet could undo its own append-only rule. Its migrations run as another role.
15. Two instances worked on the same rows, and one slow lookup delayed the rest. Rows are claimed, by a few workers.
16. The stand-in forgot everything on a restart. It has a small database.

## Decided while building

- **Age alone never calls for a person.** The plan said "after 12 h without an outcome → needs a person". But `processing` is
  an answer, and real payouts take days. So only silence counts: 12 h without hearing from the network about it, or, after
  12 h, the network having never heard of it. It is never sent again then, since the network may have dropped the key, but
  the questions go on, and a clear outcome still settles it. One that needs a person because the amount differs stays so.
- **The page keeps a payment's key until an answer says what happened.** After a 500 the money may have moved.
- **The comparison of the books asks, too.** A payout can come back from the bank while nobody listens, and the network gives
  its event up after a minute. So whatever the comparison can't explain is asked about once more, and again only when
  the network says something else. (QA's finding: the money was gone for good.)
- **A step of a cash-out has two guards, its key and "each step once",** and two copies at the same moment can meet either
  first. The lesson's `ON CONFLICT` names the key only, so the second copy was refused and a paid cash-out ended with
  a person. Here no constraint is named, and funding-service looks at what is recorded before it believes a refusal.
- **One service may hold 120 of the gateway's 300 places,** so one that stopped answering can't shut the others out.
- **Six caller tokens** instead of two, one per link, so nobody sees a token meant for somebody else.

## Added beyond the lesson

- The React UI: the wallet, each movement's story, Books for the operator, Outside world for the faults and the crowd.
- People with handles, linked cards and banks, notes, activity in keyset pages, notifications with a bell.
- The ledger check and the comparison with the network, kept as records.
- The showcase's production defaults (README).
