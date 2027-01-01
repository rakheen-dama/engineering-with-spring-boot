# Freshness

`countedUpTo`: **every loan that was answered with 202 before that moment is in the figures.** Later ones may be. How it comes about: `counting.md`, "The mark". Test vectors, with the lines word for word: `vectors/freshness.json`.

## Whose clock

| Time | Whose |
|---|---|
| `receivedAt`, and `acceptedAt` in the 202 (taken after the commit) | loan-ingest's |
| `countedUpTo` (less 250 ms), `computedAt` | loan-counter's |
| `serverTime`, sent with every answer | top-titles' |

All are cut to the millisecond, never rounded up. The page's own clock is used for nothing: every age is `serverTime` minus something in the same answer. The servers' clocks are assumed to agree to 250 ms.

## The four states

top-titles works out `state` with every answer; the page adds the fourth.

| State | When | The line |
|---|---|---|
| `stopped` | `serverTime − computedAt` > 10 s | "Counting has stopped. Figures as of 14:03:07" |
| `live` | else, `serverTime − countedUpTo` ≤ 10 s | "Every loan handed in up to 4 seconds ago is counted" |
| `catching-up` | else | "Counted up to 14:03:07; about 18,200 loans waiting" |
| `offline` | the page has no answer to its last question | "Can't reach the board. Figures from 14:03:07" |

- **The time shown is always `countedUpTo`,** in the network's zone, seconds cut off; if its date there isn't `serverTime`'s: "23:49:58 on 30 December". While offline, `serverTime` is that of the last answer.
- Seconds in `live` are rounded **up**, at least 1 ("1 second ago").
- `waiting` is about: offsets not yet read, commit markers included. From 1,000 on to the nearest 100, from 100 on to the nearest 10, with commas; "1 loan"; 0: the part from the semicolon on is left out.
- `incomplete: true` adds: "Some loans are missing from these figures." *(Decided here.)*
- On `today`, one more line, always: "Vans and desks without signal can hand in loans up to 7 days later."

**`stopped` is about publications, not about loans:** a publication goes out every 2 s even if nobody lends a book. Counting, a shard, Postgres or Kafka away: there is none, and after 10 s the board says so. One transaction that stays open: publications go on, `countedUpTo` stands still, and the board is `catching-up`.

## Asking

- The page asks 2 s after it asked last (1.8 to 2.2 s, at random), never twice at once, and gives a question up after 5 s. A hidden tab doesn't ask; shown again, it asks at once.
- **`offline` after the first question that fails,** whatever the reason: no answer, 502, 503 `figures-unavailable`, 504. Only a single `busy` isn't: the second in a row is.
- `offline` keeps the last figures, dimmed. The next good answer ends it, without a reload.
- An answer whose `revision` is lower than the one shown **for the same window** is dropped, as if it hadn't come; its `state` too.
- A page that never had an answer shows no figures and says "Can't reach the board." alone.
