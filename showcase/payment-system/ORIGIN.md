# Origin

**Source:** [`system-designs/payment-system`](../../system-designs/payment-system/README.md), last changed in commit
`1d388e95eb0f93c647c73fa48b86a3cfdd004468`, read at `e45821e7910c75477c2e4d5dabb97663cd06a96f`. Planned and approved on
2026-12-18 ([PLAN.md](PLAN.md), with the decisions at its end).

The code started from the lesson's services and was reshaped. It does not depend on lesson code.

## The scenario these choices assume

Many small merchants, card payments only, and a card network that is slow, sometimes loses answers, and has the last
word on what was charged. Never charging twice matters more than answering fast. A few dozen payments per second.

## Choices kept

| Concern | Kept | From the lesson | Switch to … if |
|---|---|---|---|
| Merchant authentication | signed requests: HMAC over time, nonce, method, path, idempotency key and body; 5 min window, a nonce works once | ep 2, `SignedRequestsTest` | merchants expect a bearer secret key over TLS: then hash it at rest and add key rotation |
| Who sees the card number | our iframe encrypts it with the vault's public key; only the vault can read it | ep 3, `EncryptedFieldsTest` | – |
| How long the vault keeps it | minutes: a token is good for one charge, and the ciphertext is erased after it, or after 15 min | not in the lesson, which keeps it | saved cards: keep the ciphertext under a customer, with KMS keys and key rotation |
| Retries, double clicks | a conditional claim of the payment, and the idempotency key in the same transaction | ep 4, `IdempotencyKeyTest` | – |
| Where the network call sits | record, commit, call with no connection held, record the outcome | ep 5, `RecordThenCallTest`; measured: 30 charges/s from 0 to 1,000 ms of latency, in a transaction 11.4/s | – |
| No answer from the network | ask: the payment stays `processing` and an inquiry settles it; never received means reverse first, then fail | ep 7, `InquireTest`; measured at 5% lost answers: failing at once charged 16 of 300 twice, asking 0 | the checkout must answer at once: reverse (11 extra attempts per 300 at 5% lost) |
| We die in the middle of a charge | a sweeper makes a charge left `pending` for 60 s `unknown`, so it is asked about like a lost answer; the settlement file is the backstop | ep 8, `SettlementFileTest`, joined with ep 7's path | the network answers no inquiries: the settlement file only |
| History and audit | Debezium reads the write-ahead log → Kafka → append-only history | ep 6, `ChangeDataCaptureTest`, `ConnectorOutageTest`, `QuietDatabaseTest` | changes only ever come from the app: an outbox, about 760 MiB less in use |
| Telling merchants | deliveries stored from the change stream, signed, retried with backoff, claimed with a lease | ep 9, `StreamNotifyTest`; the lease and the address check at connect time from [webhooks](../webhooks/ORIGIN.md) | – |
| Accounting | double entry, append-only, one journal per event, checked at commit by the database | ep 10, `DoubleEntryTest`, `LedgerConstraintTest` | refunds, fees or payouts: new kinds of journal, the same tables |

The measurements are the lesson's; its README has their setup.

## Dropped

- Every ❌ option: check-then-act, the network call in a transaction, failing on a timeout, the audit table, webhooks
  sent inside the request, the balance table, the API-key login, and the shop's `merchant-server` and `hosted-fields`
  modes. Also reversing as the policy for a lost answer, which works but costs attempts.
- The option properties, the interfaces left with one implementation, and the seams (`ChargeHooks`, `ExchangeObserver`,
  the clocks). QA kills containers and uses the stand-ins' fault controls instead.
- The plain `card` forms of `/v1/tokens` and of a charge: no service but the vault has a type that can hold a number.
- Load-test code. The lesson's measurements stay in its README.

## Gaps in the lesson's code, closed here

Each has a test that failed first.

1. Settlement never looked at the last minutes before midnight. A run's window now starts one margin earlier.
2. Running a settlement date twice recorded its discrepancies twice. Now one row per (reference, kind), which closes
   itself when a later file agrees.
3. payment-service couldn't start while Kafka Connect was down. It registers the connector in the background; only
   the very first start waits for a saved position.
4. The change stream's password was readable in Connect's REST API and config topic. Both now hold a placeholder.
5. An open payment missing from the file was failed without a reversal. Now it is reversed first.
6. A failed connector task stayed failed. The background loop restarts it.
7. The stand-ins forgot everything on a restart. Each has a small database.

## Added beyond the lesson

- The React dashboard with three accounts, sessions in Redis, CSRF tokens, and at most 10 sign-in tries per username
  and minute.
- A caller token per link between two services, and a network per reason to talk.
- Merchants' signing keys and webhook secrets encrypted in their tables.
- Payment lists in keyset pages, cancel, reviewing a discrepancy, open items in the clearing account, the delivery log.
- The showcase's production defaults (README).
