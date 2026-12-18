# Contracts

What Pennywell's services, the UI and the stand-in for the outside world promise each other. `PLAN.md` says what and why;
this folder says exactly how, so that both sides of a call can be built without talking. Where the plan left something
open, it was decided here ("Decided here"). Nothing is shared as Java: each service has its own records, refuses request
fields it doesn't know, and ignores response and event fields it doesn't know.

| File | What |
|---|---|
| `openapi/public-api.yaml` | `/api` and the webhook address at the gateway: what the UI, QA and the crowd call |
| `openapi/postings-api.yaml` | `/internal` at wallet-service: what funding-service posts |
| `openapi/network-api.yaml` | `/v1` at outside-world: the payment network, as funding-service sees it |
| `openapi/demo-api.yaml` | `/api/demo`: the stand-in's faults and crowd |
| `events.md`, `events/*.schema.json` | the wallet's event on Kafka, what people are told, the network's signed event |
| `vectors/network-signature.json` | signatures that must pass and must not: test your code against them |

`ContractsTest` (`./gradlew -p showcase :digital-wallet:e2e-tests:contractsTest`, a few seconds, no containers) checks that
all of this parses, that the examples fit the schemas, that the vectors hold with Java's crypto (they were made with
Node's), and that the tables of error codes and caller tokens below are the code's.

## Who owns what

The gateway sends each path to one service, **unchanged** (except the docs). `x-service` in the OpenAPI files says the same per
operation.

| At the gateway | Goes to | Who may |
|---|---|---|
| `GET /api/switcher/people`, `POST /api/people` | wallet-service | anyone, with the account switcher on |
| `GET /api/people/{handle}`, `/api/wallet`, `/api/transfers`, `/api/movements`, `/api/movements/{id}`, `/api/outbox` | wallet-service | a person |
| `/api/books/ledger` | wallet-service | the operator |
| `/api/payment-methods`, `/api/top-ups`, `/api/top-ups/{id}`, `/api/cash-outs`, `/api/cash-outs/{id}` | funding-service | a person |
| `/api/books/network` | funding-service | the operator |
| `POST /webhooks/payments` | funding-service | whoever has the network's secret |
| `/api/notifications`, `/api/notifications/read` | notification-service | a person |
| `/api/demo/**` | outside-world | anyone, with the account switcher on; no route without its address |
| `/api/docs/<service>` | that service, as `/v3/api-docs` | anyone |
| `/api/meta`, `/api/system/health`, `/api/docs/gateway`, `/swagger-ui/**` | the gateway itself | anyone |
| anything else under `/api` or `/webhooks` | nobody: 404 `not-found` | – |
| the rest | the UI's files from the jar; a path that isn't a file gets the page | – |

`/internal/**` and `/v1/**` are never routed. A route's id is `<service>:<what>`: the gateway's `UpstreamErrors` names the
service from it.

| Data | Owner |
|---|---|
| people, handles, accounts, balances, movements, entries | wallet-service |
| linked cards and banks, top-ups, cash-outs, the network's events, the comparison with the network | funding-service |
| notifications | notification-service |
| charges, payouts, faults, the crowd's runs | outside-world |

## Who is calling

**The account switcher stands in for a sign-in.** The UI sends `X-Acting-As`: a user id (`usr_` + 24) or `operator`. In the
gateway, one class (`AccountSwitcher`) turns it into who is calling; a verified token would replace that class.

| | |
|---|---|
| The switcher is off, the header is missing or not of that form | 401 `not-signed-in` |
| A person on `/api/books/**`, the operator on a person's path | 403 `wrong-role` |
| `/api/switcher/people`, `POST /api/people`, `/api/demo/**` | need no header, but the switcher on; otherwise 401 |
| A user id nobody has | the service finds out: 401 `person-unknown` |

On every route the gateway drops what the client sent as `X-Acting-As`, `X-User-Id`, `X-Caller-Token`, `Cookie` and
`Authorization`, and sets its own:

| Header | From | Means |
|---|---|---|
| `X-Caller-Token` | every service that calls another | which service is calling |
| `X-User-Id` | the gateway only | on behalf of this user id, or `operator`. Absent on open paths |
| `traceparent` | every service that calls another | the trace, and whether it is recorded: the caller decides, and everyone follows |

A service believes `X-User-Id` because only the gateway's token opens the paths that read it, and still checks for itself:
every query about a person's things is filtered by it, and `/api/books/**` wants `operator` (else 403 `wrong-role`). Missing where
it is needed, it is a 400: a bug of the gateway's. **A user id opens an account, so it is a secret between a person and the
switcher:** other people's are never in an answer, a fact or a log line. People know each other by handle.

## Caller tokens

One secret per caller and callee: neither notification-service nor the stand-in, which the gateway also calls, ever sees a
token that the wallet would accept. Compared in constant time; none or an unknown one is 401 `caller-unknown`, a known
caller on a path that isn't its own 403 `caller-not-allowed`. Every service has the filter (`web/CallerTokens`) and its rules
(`web/CallerRules`); **a path without a rule is refused**, so add the rule with the path.

| Variable | Callee | Opens |
|---|---|---|
| `GATEWAY_TO_WALLET_TOKEN` | wallet-service | `/api` |
| `FUNDING_TO_WALLET_TOKEN` | wallet-service | `/internal` |
| `GATEWAY_TO_FUNDING_TOKEN` | funding-service | `/api`, `/webhooks/payments` |
| `GATEWAY_TO_NOTIFICATION_TOKEN` | notification-service | `/api` |
| `FUNDING_TO_NETWORK_TOKEN` | outside-world | `/v1` |
| `GATEWAY_TO_OUTSIDE_TOKEN` | outside-world | `/api/demo` |

The gateway's tokens also open `/v3/api-docs`. Management ports need none, and no route reaches them.

## Error codes

Every error is a ProblemDetail (`application/problem+json`) with a `code`. Programs read the code, people the detail. A
message never repeats a value that was sent.

| Code | Status | From | When |
|---|---|---|---|
| `invalid-request` | 400 | any | the body, a header or a parameter is wrong; `errors: [{field, message}]` |
| `path-not-plain` | 400 | any | dot segments, `;`, encoded dots; at the gateway also `//`, and any `%` under `/api` and `/webhooks` |
| `not-found` | 404 | any | no such thing, or not yours |
| `method-not-allowed` | 405 | any | |
| `body-too-large` | 413 | any | over 64 KB |
| `unsupported-media-type` | 415 | any | |
| `headers-too-large` | 431 | any | from Tomcat, before our code |
| `unexpected` | 500 | any | a bug; the log has it |
| `busy` | 503 | any | too many requests at once (refused before anything else, so without `X-Trace-Id`; at the gateway also more than one service's share of 120, which `service` then names), or a lock, a query or a free connection took too long. Nothing was done: send it again. With Retry-After |
| `database-unavailable` | 503 | services | with Retry-After. If the connection broke during the commit it may have been done: send it again with its key |
| `caller-unknown` | 401 | services | see "Caller tokens" |
| `caller-not-allowed` | 403 | services | see "Caller tokens" |
| `upstream-unavailable` | 502 | gateway | `service` names who couldn't be reached |
| `upstream-timeout` | 504 | gateway | `service` names who didn't answer in 25 s |
| `not-signed-in` | 401 | gateway | see "Who is calling" |
| `wrong-role` | 403 | gateway, services | see "Who is calling" |
| `person-unknown` | 401 | wallet-service, funding-service | nobody has this user id; the UI goes back to the switcher |
| `handle-taken` | 409 | wallet-service | |
| `payee-unknown` | 422 | wallet-service | nobody has the handle in `to` |
| `payee-is-payer` | 422 | wallet-service | |
| `insufficient-funds` | 422 | wallet-service, funding-service | the detail is "You have 70.00"; `balance` in cents |
| `idempotency-key-reused` | 422 | wallet-service, funding-service, outside-world | the key came with another request before |
| `movement-recorded` | 409 | wallet-service | internal: this step or the other outcome was posted under another key |
| `cash-out-not-held` | 409 | wallet-service | internal |
| `cash-out-not-paid` | 409 | wallet-service | internal |
| `check-running` | 409 | wallet-service, funding-service | a check of the books is under way |
| `payment-method-unusable` | 422 | funding-service | not theirs, or a bank where a card is needed |
| `signature-invalid` | 400 | funding-service | the network's event |
| `wallet-unavailable` | 503 | funding-service | before anything was recorded |
| `network-unavailable` | 503 | funding-service | linking, or comparing the books |
| `charge-refused` | 422 | outside-world | a clear no, for good |
| `payout-refused` | 422 | outside-world | a clear no, for good |
| `network-quiet` | 504 | outside-world | after 10 s without an answer |
| `payout-not-paid` | 409 | outside-world | only a paid payout can be sent back |
| `crowd-busy` | 409 | outside-world | one run at a time |
| `pennywell-unavailable` | 502 | outside-world | the crowd couldn't look up who it is to pay |

## Idempotency keys

- `POST /api/transfers`, `/api/top-ups` and `/api/cash-outs` need `Idempotency-Key`: 1 to 255 printable characters without
  blanks, else 400 on the field `Idempotency-Key`.
- **A key belongs to one person and one path.** Two people may choose the same; so may one person for a transfer and a
  top-up. funding-service's postings have keys of their own (owner `funding-service`, which is no user id).
- The same key with the same request gives the first one's result with 200, however many come at once. With another request
  it is 422 `idempotency-key-reused`. The same means the same fields with the same values (an absent note and a null one are
  the same).
- **A refused transfer leaves no trace, and its key is free.** A refused cash-out (422 `insufficient-funds`) is recorded, and
  its key answers 422 again.
- **The UI makes a key when the form opens and keeps it until an answer says what happened to the request:** 200, 201, 202, or a
  refusal with a code from the table above (4xx). No response, any 5xx (a 500 too: the payment may have been committed before
  something broke) and anything that isn't one of our answers say nothing, so the next try uses the same key.
- Transfers' keys are kept as long as the movement: for good. So are the others'.

## Posting core (wallet-service)

`ledger.Ledger.post(Posting)` is the only way money moves. One transaction, five statements:

1. `INSERT INTO movements … ON CONFLICT DO NOTHING`: claims the key and, for a top-up or cash-out, the step. A copy waits
   here for the first to end, then answers from its row or takes over. No constraint is named: of two copies at the same
   moment, the second may meet `one_outcome` before the key. Nothing under its key, and the step is somebody else's: 409.
2. One `SELECT … FROM balances … ORDER BY account_id, part FOR UPDATE` for every row the movement touches.
3. The payer's rows are added up and compared with the amount. Then the entries, and
4. the balances, by the same amounts.
5. The event, into the outbox.

**What an account's balance is made of.** `accounts` says whose it is; `balances` has the money, in `parts`: one row for a
person, eight for a shop and for each of the wallet's own accounts. A payment *into* an account goes to the next part in
turn and locks that row only. Whoever *spends* from a shop locks all its rows and takes from them in order until the amount is
covered, so there can be several entries. The wallet's own accounts are never checked: their parts may be below zero, and
their sum is what counts. Nothing outside wallet-service knows about parts, except the fact `part`.

**No foreign key from `movements` to `accounts`, and none from `entries` to it:** checking one share-locks the account's row,
which would make a shop's a busy row again. `entries` refers to the rows of `balances` the movement has locked anyway.

**The walls** (V1, V3): `movement_adds_up` at commit (deferred; a movement has entries and they cancel out, and a finished one
takes no more, not even a set that cancels out), `nobody_below_zero`, `one_top_up`, `one_hold`, `one_outcome`, `one_return`, and `cash_out_step_follows` (paid or
given back only after a hold, returned only after paid, with the same amount and account). The service works as `wallet`,
which may `SELECT` and `INSERT` movements and entries and no more; `wallet_owner` owns the tables and runs the migrations.
**A new table needs its `GRANT` in the migration that creates it.**

| Kind | From | To |
|---|---|---|
| `transfer` | who pays | who is paid |
| `top_up` | `sys:funding` | the person |
| `cash_out_hold` | the person | `sys:on-hold` |
| `cash_out_paid` | `sys:on-hold` | `sys:paid-out` |
| `cash_out_given_back` | `sys:on-hold` | the person |
| `cash_out_returned` | `sys:paid-out` | the person |

## Top-ups and cash-outs (funding-service)

| Top-up | Means | Next |
|---|---|---|
| `pending` | recorded; the network hasn't said how it ended | `credited`, `declined`, `needs_person` |
| `credited` | the charge succeeded for this amount, and the money is in the wallet | – |
| `declined` | the charge failed, or was refused | – |
| `needs_person` | it was charged with another amount, the wallet won't credit it, or the network couldn't say anything about it for 12 h. Nothing was credited. The UI says "we're looking into it" | after those 12 h only: `credited`, `declined` |

| Cash-out | Means | Next |
|---|---|---|
| `requested` | recorded; the wallet hasn't confirmed the hold | `on_hold`, `refused`; `needs_person` when the wallet refuses the hold for anything but the balance |
| `on_hold` | the money is held; the bank hasn't been asked, or we can't tell | `sent`, `unconfirmed`, `given_back` |
| `sent` | the network has accepted it | `paid`, `given_back` |
| `unconfirmed` | the network didn't answer: the money stays on hold, and we ask | `sent`, `paid`, `given_back` |
| `paid` | the bank has it | `returned` |
| `given_back` | the bank said no; the money is back | – |
| `returned` | the bank had it and sent it back; the money is back | – |
| `refused` | there wasn't enough money. Nothing was held | – |
| `needs_person` | another amount, a step the wallet won't book, or nothing heard from the network for 12 h. The money stays on hold (unless the hold itself was refused) | after those 12 h only: `paid`, `given_back` |

- **`paid` isn't quite the end:** an event for a paid cash-out makes the worker ask once more, and so does a comparison of the
  books that finds a difference ("The books"). Only `returned` changes it.
- **Silence, and only silence, needs a person by age.** `processing` is an answer: the worker goes on asking at the longest wait,
  for days if need be. When the network has not answered for 12 h, or 12 h after the request has never heard of it, the
  request is shown as `needs_person`. It is never sent again after that (the network may have dropped our key), but the
  questions go on, and a clear outcome still settles it. One that needs a person for another reason stays as it is.
- **A step that moved money names the ledger's movement** (`movementId`), so nobody has to look for it.
- **Told `movement-recorded`, it looks before it decides** (`GET /internal/postings`): the same step with the same amount is
  its own, from a try it had given up on. The other outcome needs a person.
- A cash-out stays `paid` if the wallet refuses to book its return. The log says so, and Books shows it as unexplained.
- **The answer waits for the money:** `credited`, `given_back` and `returned` are set after the wallet has posted it. A
  posting without an answer is repeated with its key on the next round.
- **What the network asked is compared with what it did:** a charge or payout of another amount is booked by nobody.
- **Open** means: a top-up that is `pending`, a cash-out that is `requested`, `on_hold`, `sent` or `unconfirmed`.
- `learnedBy`: `event` when the worker's round was started by an event, `lookup` when by the clock, `answer` when the network's
  answer to the request itself settled it (a clear refusal).
- **A clear refusal is 422 `charge-refused` or `payout-refused` and nothing else** (`network-api.yaml`). Any other answer but 200 and
  201, and none, is *no answer*: after it, the only way to an outcome is to ask.

**The worker.** `next_check_at` is 30 s after creation, 5 s after an unanswered payout, now after an event, then 5 s, 10 s, 20 s …
up to `SETTLE_CHECK_MAX` after each question. Claim (`FOR UPDATE SKIP LOCKED`), move `next_check_at` on, commit, and only then ask. While
more is due than there are free workers (4), the next is claimed as soon as one is free, without waiting for the poll.
When the network has never heard of the reference, send it again under the same key, for 12 h at most, with one exception: a cash-out that
is `requested` gets its hold first.

## The books

Two checks, each on request, a minute after the service starts and every 10 minutes, one at a time, and each keeps its results.

**The ledger** (wallet-service): every movement's entries add up to 0, every account's balance is the sum of its entries, all
balances together are 0. One snapshot (`REPEATABLE READ`), 20 s at most. `SET LOCAL statement_timeout` isn't enough for that: the
pool's connections also have a socket timeout of 10 s, so raise it on the check's connection (`setNetworkTimeout`).

**The network** (funding-service): reads all charges and payouts from the network, page by page, its own top-ups and
cash-outs, and the ledger's `/internal/totals`. For each reference that either side knows:

| | |
|---|---|
| `there` | a charge: its amount once `succeeded`, else 0. A payout: its amount while `paid`, else 0 |
| `here` | the amount in our record; 0 when we have none |
| `booked` | `here` for a `credited` top-up and a `paid` cash-out, else 0 |

`there = booked` needs no mention. Otherwise it is a *difference*: `in_progress` when our record is open, `needs_person` when
it waits for a person, `unexplained` in any other case. A reference that is `needs_person` is always listed.
`unexplained` is the sum of `|there − booked|` over the unexplained ones, plus what the ledger's totals differ from the sums of
`booked` (`|toppedUp − Σ|` and `|paidOut − Σ|`). Money moves while this is read, so before anything is called unexplained, all of
it is read again after 2 s, and only what is unexplained both times is. `onHold` compares `sys:on-hold` with the sum of the cash-outs
that are `on_hold`, `sent`, `unconfirmed`, or `needs_person` after a hold; when they differ, that is read again too. (One that is
`requested` may have its hold already, if the wallet's answer was lost; the worker finds out within seconds of its 30.)

**What is unexplained is asked about once more.** The network gives an event up after a minute, so one that came while we were
away is lost. For every top-up or cash-out of ours that is unexplained, the comparison makes it due, and the worker asks and
books what the network answers. It remembers what the network had said (`asked_about`): a difference that stays is for
a person, and isn't asked about again until the network says something else.

## Facts

What the backend says it did, for the "Behind the scenes" panel: `{key, text}`, in a `facts` list on the answer. The text is
ready to show; the UI may pick an icon by key. Never a token, a card number, a user id or another person's balance.

| Key | From, on | Text, for example |
|---|---|---|
| `locked` | wallet-service, transfer | "locked 2 accounts in id order, waited 3 ms; 2 entries, sum 0; one transaction" |
| `replayed` | wallet-service, transfer and posting | "answered from key: first used 14 s ago, nothing moved" |
| `part` | wallet-service, transfer into a split account | "credited to part 5 of 8 of Chloe's Café's account: no queue on one row" |
| `outbox` | wallet-service, outbox | "notifications are up to date", "notifications behind: 12 waiting in the outbox" |
| `no-answer` | funding-service, top-up and cash-out | "no answer after 5 s: 20.00 stays on hold, asking again at 14:03:22" |
| `asking` | funding-service, any open one | "asking the network again at 14:03:22 (question 3)" |
| `learned` | funding-service, one that ended | "outcome learned by lookup; no event had come", "outcome learned from an event, then asked to be sure" |
| `notified` | notification-service, notification | "notification stored 240 ms after the money moved" |

## Names QA relies on

| Where | Names |
|---|---|
| Containers | `showcase-digital-wallet-<service>-1`: `gateway`, `wallet-service`, `funding-service`, `notification-service`, `outside-world`, `postgres`, `kafka`, `jaeger` |
| Databases | `wallet`, `funding`, `notification`, `outside`; as `postgres` with `POSTGRES_PASSWORD` |
| `wallet` (V1 has every column) | `accounts` (`id`, `user_id`, `handle`), `balances` (`account_id`, `part`, `amount`), `movements` (`id`, `kind`, `from_account`, `to_account`, `owner_account`, `amount`, `reference`, `key_owner`, `idempotency_key`), `entries`, `outbox` (waiting: `sent_at IS NULL`), `ledger_checks` |
| `funding` | `payment_methods`; `top_ups` and `cash_outs` (`id`, `user_id`, `account_id`, `idempotency_key`, `amount`, `status`, `learned_by`, `network_id`, `next_check_at`, `created_at`); `network_events` (`id`, `type`, `reference`, `received_at`); `network_checks` |
| `notification` | `notifications` (`movement_id` as primary key, `user_id`, `text`, `occurred_at`, `stored_at`, `read_at`) |
| `outside` | `charges`, `payouts`, `events`, `faults`, `crowd_runs` |
| Deadlocks | `SELECT deadlocks FROM pg_stat_database WHERE datname = 'wallet'`; a backend reports them up to a second late |
| Kafka | topic `wallet.movements`, `wallet.movements.dlt`, group `notification-service` |

A shop's balance in cents: `SELECT sum(amount) FROM balances WHERE account_id = …`.

## Rules for every service

- **Timeouts are deadlines of the whole call,** connection and body included (PLAN.md's table; the values are in each service's
  yaml). `support/Http` builds such a client. A deadline reached inside the body is a `RestClientException`, not a
  `ResourceAccessException`: treat both as no answer. No call is retried, except where the plan's table says so.
- **Never hold a database connection while waiting for another service.**
- **Waiting is bounded.** A service works on so many requests at once (`web/RequestLimit`), and a request waits 1 s for a
  database connection.
- **Readiness is the database only** (`support/DatabaseHealth`: a pool that is merely busy is UP). Kafka, the network and other
  services don't count.
- **Background work** logs one line when the database or Kafka goes and one when it is back (`support/PollLog`), and continues the
  `traceparent` stored with its row (`support/TraceContexts`).
- **Errors** go through `web/ApiErrors`, refusals through `support/Refused`, whose `Code` has every code from the table above
  already. A code you don't use, or a new one, changes the table with it.
- **Ids:** `usr_`, `acc_`, `mv_`, `pm_`, `tu_`, `co_`, `ch_`, `po_`, `evt_`, `run_` + 24 of `0-9A-Za-z`, random (SecureRandom); the
  network's payment methods `npm_…`. Treat other services' ids as opaque.
- **User ids** are cut out of every span (`web/Observations`): whoever may read traces mustn't find one.
- **JSON:** camelCase, times as ISO 8601 UTC, amounts as whole cents, absent values as `null` rather than left out.
- **Config:** each `<service>.yaml` is complete. Bind it with a `@ConfigurationProperties` record; a new variable goes into
  `.env.example` too.

## Decided here

The plan left these open:

1. **Six caller tokens,** one per link, where the plan counts two (reason under "Caller tokens").
2. **Paths stay the same behind the gateway,** so that each service's own API docs show the public ones.
3. **`X-Acting-As` and `operator`:** the operator is one more choice in the switcher, with a role that the gateway and the
   services both check.
4. **User ids are only in the switcher's list.** The crowd plays Ada and Ben by looking them up there, as the UI does.
5. **The switcher's list** leaves out the crowd's customers and stops at 50, with a search: every QA run opens more people.
6. **A person has one account.** `accounts` holds both; ids stay apart because the one is a credential and the other isn't.
7. **One event per movement, for one person,** keyed by them. The payer of a transfer isn't told. This halves what the rush
   writes, and keeps each person's notifications in order in one partition.
8. **Cards and banks are linked with the network's test tokens,** as if its form had been filled in. `last4` and a network id
   is all we keep.
9. **An overcharge is `needs_person`,** listed with 11.00 there, 10.00 here and nothing booked (J8).
10. **The comparison with the network reads everything each time.** Like the ledger check, it would need daily closing totals
    for a large ledger.
11. **Quiet holds each call for 10 s and then answers 504,** so that a forgotten call ends. Every caller has given up by then.
12. **Reading what happened stays possible while money can't move:** nothing in `GET` waits for another service.
13. **`busy` covers more than in the payment-system app:** waiting in vain for a connection while the pool has all of its own
    is `busy`, not `database-unavailable`, and so is a deadlock. Both mean "send it again", and nothing is down.

## Risk checks

2026-12-18, Apple M1 Pro, Docker Desktop, `postgres:18.7-alpine` without limits, wallet-service's own configuration (20
connections). Other work was running on the machine, so compare rows within a table, not with other days.

**The posting core** (plan risk 1; `wallet-service/src/test/…/ledger`). The lesson's contracts for episodes 2, 3, 4, 4b, 5 and 10
were ported first. Before the walls and the per-sender keys existed, the tests for them failed for the right reason: a
movement without entries, entries that don't cancel out and a balance below zero were *let through*, entries could be
changed by the service's user, a cash-out was paid and given back, and Ada's `top-up:…` key blocked her own credit. All pass now.

Payments per second into one account, medians of 3 rounds of 5 s (`measureBusyAccount`), straight into `Ledger.post`:

| Customers at once | one row | eight rows | ratio | eight rows without the commit triggers |
|---:|---:|---:|---:|---:|
| 1 | 480 | 468 | 1.0 | 514 |
| 4 | 709 | 1,464 | 2.1 | 1,524 |
| 16 | 647 | 2,170 | 3.4 | 2,260 |
| 64 | 627 | 2,027 | **3.2** | 2,170 |
| 64, one processor | 628 | 2,149 | 3.4 | 2,262 |

Through the web layer (`--args=http`, the client in the same process):

| Customers at once | one row | eight rows | ratio | eight rows, p99 | refused, eight rows |
|---:|---:|---:|---:|---:|---:|
| 40 (the lunch rush) | 595 | 1,635 | 2.7 | 64 ms | 0 |
| 64 | 597 | 1,731 | **2.9** | 107 ms | 0 |

- **The ratio is above the lesson's 2×.** One row is the same ceiling as there (about 600/s, one payment at a time); eight rows
  go further because a payment needs fewer round trips (one lock statement, entries and balances in one each).
- **The triggers cost 4 to 9%.**
- **Measured again when V3 made the entries' trigger look at its movement, and the key's claim cover each step** (the same day,
  before and after; the machine was quieter the second time, so compare within a run). Eight rows, payments per second with and
  without the triggers:

  | Customers at once | before: with / without | cost | after: with / without | cost |
  |---:|---:|---:|---:|---:|
  | 16 | 1,546 / 1,607 | 4% | 1,812 / 1,918 | 6% |
  | 64 | 1,557 / 1,704 | 9% | 1,777 / 1,943 | 9% |

- **One busy row is unfair.** Whoever has just been served is often first in line again, so a few wait very long: with 40
  customers paying one *person* for 5 s on end, p99 was 605 ms and 13 of about 9,000 payments were answered `busy`.
  That is safe (nothing moved; the retry has its key), and such an account should be opened as a shop. With one processor and
  64 callers straight on the ledger, waiting for a connection starves in the same way (649 of about 33,000); over HTTP with
  every processor it didn't happen.
- **J2.1's back and forth:** 200 payments, 32 at once, two rows: 0.3 s, 200 paid, no refusals, five times out of five.

**The two claims the plan couldn't check:**

| Claim | Result |
|---|---|
| `lock_timeout` ends the wait for another request's key | **Yes.** The copy ended after 1,528 ms with `canceling statement due to lock timeout`, while inserting into the unique index (`KeysTest.theWaitForAnotherRequestsKeyIsBounded`). A transaction is bounded at 5.5 s as the plan adds it up |
| Services follow the caller's trace sampling | **Yes.** With sampling at 100%, a request whose `traceparent` says "not sampled" leaves no span, and one that says "sampled" does (`TraceSamplingTest`, wallet-service; the others have the same configuration). Spring Boot's sampler asks the parent first. With `management.tracing.export.enabled=false`, as most tests have it, nothing is propagated at all. The other way round, anybody can have their request recorded at the gateway by sending a sampled `traceparent`: fine here, worth knowing in production |
