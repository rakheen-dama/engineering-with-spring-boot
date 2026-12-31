# Contracts

What Dueslip's parts promise each other. `PLAN.md` says what and why; this folder says exactly how, so that every part can be built without talking. Where the plan left something open, it was decided here ("Decided here"). Nothing is shared as Java: each service has its own records. Request fields that aren't listed are refused; everybody
ignores answer and event fields they don't know. Times are ISO 8601, UTC, always three digits of milliseconds, cut and never rounded.

| File | What | For |
|---|---|---|
| `openapi/handing-in.yaml` | `POST /v1/loans` | loan-ingest, gateway, desks, QA |
| `openapi/board.yaml` | the board, a title, the sheets, the counting room, and the gateway's own two | top-titles, gateway, UI, desks, QA |
| `openapi/stand-in.yaml`, `stand-in.md` | the stand-in's buttons, and how it lends, repeats and compares | desks, UI, QA |
| `events.md`, `events/` | the two topics: keys, headers, producers, the operator's figures | loan-ingest, loan-counter, top-titles |
| `counting.md` | tables, the flush and its order, the mark, gaps, who publishes what and when, what is kept | loan-counter, QA |
| `windows.md` | the board's and the sheets' bounds, the time zone, open and final | loan-counter, UI, QA |
| `freshness.md` | `countedUpTo`, the four states, their lines, when the page asks | loan-counter, top-titles, UI, QA |
| `redis.md` | keys, scripts, filling, reading | top-titles |
| `desk-pass.md` | a desk's pass | loan-ingest, desks, QA |
| `data/opening.csv` | the 600 titles' ids and opening figures (*ever*) | loan-counter, desks, top-titles |
| `examples/`, `vectors/` | JSON: test your code against them, from Java or TypeScript | all |

`ContractsTest` and `VectorsTest` (`g.sh :top-k:e2e-tests:contractsTest`, seconds, no containers) check that all of this parses, that the examples fit, that the vectors hold, and that the tables below are the code's. The vectors were made by a program of their own; the test works them out again from the text.

## Who owns what

The gateway sends each path to one service, **unchanged**.

| At the gateway | Goes to | Who may |
|---|---|---|
| `/v1/loans` | loan-ingest | a desk with its pass, which loan-ingest checks |
| `/v1/board/{window}`, `/v1/titles/{titleId}` | top-titles | anyone |
| `/v1/sheets`, `/v1/sheets/{kind}/{id}`, `/v1/sheets/{kind}/{id}/csv` | top-titles | anyone |
| `/api/counting` | top-titles | anyone, with `COUNTING_ROOM` on, else 404 |
| `/api/demo/desks`, `/api/demo/lending`, `/api/demo/van`, `/api/demo/line`, `/api/demo/lost-answers`, `/api/demo/comparison` | desks | anyone, with `DEMO` on, else 404 |
| `/api/docs/<service>` | loan-ingest, top-titles, or desks with `DEMO` on, as `/v3/api-docs` | anyone |
| `/api/meta`, `/api/system/health`, `/api/docs/gateway`, `/swagger-ui/**` | the gateway itself | anyone |
| anything else under `/v1` or `/api` | nobody: 404 `not-found` | – |
| the rest | the UI's files from the jar; a path that isn't a file gets the page | – |

loan-counter has no API: nobody calls it, and only its management port listens to the others.

| Data | Owner |
|---|---|
| the topic `loans` | loan-ingest |
| `loans_0` to `loans_3`, the topic `top-titles.snapshots` | loan-counter |
| Redis `top:*`; titles and authors (a file in its jar) | top-titles |
| database `desks` | desks, the stand-in |

**Requests at once,** refused with 503 `busy` before the body is read: at the gateway 120 on `/v1/loans`, 120 on top-titles' routes, 20 on `/api/demo/**`, each counted apart; loan-ingest 128, top-titles 128, desks 32. *(Decided here: the 20, so that a stuck stand-in can't take the board's places.)*

**The gateway drops** what a client sent as `X-Caller-Token`, `Cookie` and `Authorization`, the last one except on `/v1/loans`, and sets `X-Caller-Token`. It adds `X-Trace-Id` and `Cache-Control: no-store` to every answer under `/v1` and `/api`, compresses JSON and CSV from 2 KB on *(decided here: the page's 100 rows are about 10 KB)*, and sends a
Content-Security-Policy with `connect-src 'self'`. A path must be plain (`path-not-plain`): no dot segments, `;`, `//` or encoded dot, and nothing encoded under `/v1` and `/api`: no id needs it, so a client puts ids in as they are (`encodeURIComponent` would turn `:` into `%3A`, which is refused).

## The catalogue and the opening figures

`data/opening.csv` holds the 600 titles' ids, `hw-0001` to `hw-0600`, each with at least 145 opening loans, 278,673 in all. loan-counter and desks read that very file, whose path is in `OPENING_FIGURES`; nobody keeps a copy. top-titles has `src/main/resources/catalogue.csv`, written by its builder: `titleId,title,author`, that header line, UTF-8, quoted as in RFC 4180,
the same 600 ids in the same order. Titles at most 80 characters, authors at most 60, each title once, no control or direction characters; the service doesn't start with a file that breaks this. All of them are made up by us.

A title that isn't in the catalogue is counted and shown like any other, as "not in the catalogue", with its id.

## Caller tokens

One secret per caller and callee, compared in constant time, in `X-Caller-Token`. None or an unknown one is 401 `caller-unknown`, a known caller on a path that isn't its own 403 `caller-not-allowed`. **A path without a rule is refused.** Management ports need none, and no route reaches them.

| Variable | Callee | Opens |
|---|---|---|
| `GATEWAY_TO_INGEST_TOKEN` | loan-ingest | `/v1/loans`, `/v3/api-docs` |
| `GATEWAY_TO_TITLES_TOKEN` | top-titles | `/v1/board`, `/v1/titles`, `/v1/sheets`, `/api/counting`, `/v3/api-docs` |
| `GATEWAY_TO_DESKS_TOKEN` | desks | `/api/demo`, `/v3/api-docs` |

## Error codes

Every error is a ProblemDetail (`application/problem+json`) with a `code`; `detail` is the text here. Programs read the code, people the detail. Nothing repeats a value, path or method that was sent.

| Code | Status | From | Text |
|---|---|---|---|
| `invalid-request` | 400 | any | Something in the request is not right. *(and `errors: [{field, message}]`)* |
| `path-not-plain` | 400 | gateway | This address can't be used. |
| `pass-invalid` | 401 | loan-ingest | This desk's pass isn't valid. |
| `caller-unknown` | 401 | services | Unknown caller. |
| `caller-not-allowed` | 403 | services | This caller may not do this. |
| `desk-blocked` | 403 | loan-ingest | This desk may not hand in loans. |
| `not-found` | 404 | any | There is nothing here. |
| `method-not-allowed` | 405 | any | This can't be done here. |
| `comparison-running` | 409 | desks | The books are being compared already. |
| `body-too-large` | 413 | any | The request is too large. |
| `unsupported-media-type` | 415 | any | Send JSON. |
| `too-old` | 422 | loan-ingest | These loans were lent more than 7 days ago. Nothing of this request was recorded. *(and `refused`)* |
| `clock-ahead` | 422 | loan-ingest | These loans are in the future. Check the desk's clock. Nothing of this request was recorded. *(and `refused`)* |
| `headers-too-large` | 431 | any | The request's headers are too large. |
| `unexpected` | 500 | any | Something went wrong on our side. |
| `upstream-unavailable` | 502 | gateway | A part of Dueslip can't be reached. *(with `service`)* |
| `busy` | 503 | any | Too much at once. Try again shortly. |
| `not-recorded` | 503 | loan-ingest | The loans may not have been recorded. Hand them in again with the same key. |
| `figures-unavailable` | 503 | top-titles | There are no figures to show right now. |
| `books-unavailable` | 503 | desks | The desks' books aren't answering. |
| `upstream-timeout` | 504 | gateway | A part of Dueslip took too long. *(with `service`)* |

Every 503 has `Retry-After: 1`. `refused` lists the places, from 0, of all loans that are too old or ahead; the code is the first one's. `busy` always means that nothing was recorded; 502, 504 and `not-recorded` leave that open. *(Added 2026-12-31, after the review of the gateway.)*

- **A caller who is too slow with the body** gets 408 from the gateway, with `not-recorded` on `/v1/loans` and `invalid-request` elsewhere: the same request may be sent again.
- **401 `caller-unknown` and 403 `caller-not-allowed` never reach a client.** They mean that our own tokens don't match, and a desk would give its loans up for good: the gateway answers 502 `upstream-unavailable` and logs which service it was.
- **`POST /v1/loans` needs a `Content-Length`;** without one it is a 400 whose `errors` name it.

## When something is down

| Down | What answers | What the page says |
|---|---|---|
| loan-counter, a shard, Postgres | everything; handing in goes on. Postgres: also `/api/demo/**` 503 `books-unavailable` | `stopped` |
| Kafka | the board, the sheets. `/v1/loans`: 503 `not-recorded` within 4 s | `stopped` |
| loan-ingest | the board. `/v1/loans`: 502 | nothing |
| Redis, top-titles | handing in, counting. Board and sheets: 503 `figures-unavailable`, 502/504 | `offline`, with the last figures |
| desks | everything of Dueslip. `/api/demo/**`: 502 | "The desks aren't answering", on their own screen |

**Readiness** means "can do its job": loan-ingest once every partition of `loans` answers and its 16 producers are open, and while Kafka answers; loan-counter: `counting.md`, "Connections"; top-titles: `redis.md`, "Filling"; desks: its database; gateway: itself. Every service *starts* whatever is down.
`/api/system/health` reads all of them, desks only with the demo on, and is `UP` if all are.

## Timeouts

| Call | Limit | Tries |
|---|---|---|
| page → gateway | 5 s | `freshness.md`, "Asking" |
| desk → gateway | 10 s | `stand-in.md` |
| gateway → loan-ingest | 2 s to connect, 5 s read | none |
| gateway → top-titles | 2 s to connect, 2 s read | none |
| gateway → desks | 2 s to connect, 5 s read | none |
| one exchange through the gateway, all in all | 8 s | – |
| loan-ingest → Kafka | 2 s for a request (of which 1 s for a producer) + 1 s + 1 s | the producer's own |
| top-titles → Redis | 500 ms | none; filling: every second |
| loan-counter → a shard | 2 s for a connection, 10 s for an answer | every second |
| loan-counter → Kafka: ends, publishing | 1 s | the next time |
| an open transaction | 10 s, then Kafka looks every 2 s | – |
| health at the gateway | 1 s per service, all at once | none |

## Facts

What the backend says it did, for "Behind the scenes": `{key, text}` in `facts` of a board, ready to show, in the network's time. loan-counter writes the first five into the record; top-titles adds the last. A fact with nothing to tell is left out.

| Key | On | Text, for example |
|---|---|---|
| `merged` | every board with titles | "Merged from 4 shards: 3 + 1 + 4 + 2 of the first 10 titles" *(in order of the shards; of fewer, if there are fewer)* |
| `rows` | every board, if any loans came in since the last publication | "1,840 loans since the last publication became 212 row updates" |
| `window-moved` | `last-60-minutes` | "The window moved at 14:08: 13:08 left, 14:08 came in" |
| `repeats` | every board, if there were any in the last minute | "3 requests in the last minute were repeats and not counted again" |
| `held` | every board, while a partition is `held` and its mark is the oldest and over 5 s old | "Counted up to 14:03:07 because a transaction on partition 2 is still open" |
| `computed-once` | every board | "Computed once for everyone, 0.4 s ago; this answer was one Redis read" |

## Settings the contracts rest on

The same everywhere unless the last column says otherwise.

| Setting | Value | Variable |
|---|---|---|
| the network's zone | `Europe/London` | `NETWORK_TIME_ZONE` |
| opening figures, for loan-counter and desks alike | none; Compose mounts `data/opening.csv` at `/etc/dueslip/opening.csv` for both | `OPENING_FIGURES` |
| blocked desks | none | `BLOCKED_DESKS` |
| the producers' instance number | 0 | `INGEST_INSTANCE` |
| counting room, the desks | off; Compose: on | `COUNTING_ROOM`, `DEMO` |
| summing 1 s, publishing 2 s, the page 2 s, `live` 10 s, late limit 7 days, ahead 60 s, keys 8 days, 1,000 titles, 500 loans and 65,536 bytes a request | fixed | – |

## Where each gap is closed

| Gap | Service | The rule |
|---:|---|---|
| 1 | loan-ingest, loan-counter | `windows.md`, "The two ends of a loan's time"; `counting.md`, "The flush" |
| 2 | loan-counter, top-titles, UI | `counting.md`, "The mark"; `freshness.md`, "The four states" |
| 3 | loan-counter | `counting.md`, "Reading"; `counting.md`, "Connections" |
| 4 | loan-ingest, loan-counter | `events.md`, "The two topics": declaring |
| 5 | loan-counter, top-titles | `redis.md`, "Scripts" |
| 6 | loan-ingest | `events.md`: sixteen producers |
| 7 | loan-ingest, loan-counter | `counting.md`, "Clearing up" |
| 8 | loan-counter | `counting.md`, "Where to go on"; `counting.md`, "Status" |
| 9 | loan-counter | `counting.md`, "The flush", step 5 |
| 10 | loan-counter | `counting.md`, "Publishing", step 1 |
| 11 | loan-counter | `counting.md`, "Publishing", step 7 |
| 12 | loan-counter | `windows.md`, "The sheets" |
| 13 | loan-ingest | `desk-pass.md` |
| 14 | loan-ingest | `events.md`: sixteen producers |
| 15 | loan-counter | `counting.md`, "The flush", step 1 |
| 16 | top-titles | `redis.md`, "Filling" |
| 17 | loan-counter, top-titles | `counting.md`, "The shards"; `counting.md`, "Publishing", step 5 |

## Names QA relies on

Containers: `showcase-top-k-<service>-1`: `gateway`, `loan-ingest`, `loan-counter`, `top-titles`, `desks`, `postgres`, `kafka`, `redis`, `jaeger`. Tables: `counting.md`; as `postgres` with `POSTGRES_PASSWORD` on 31120. Passes for the desks `qa-1` and `qa-2`: `desk-pass.md`, with `DESK_PASS_KEY` from `.env`.

**Ports** (all on 127.0.0.1): 31100 gateway, 31101 loan-ingest, 31102 loan-counter, 31103 top-titles, 31140 desks (these four with `bootRun` only); management 31150 to 31154 in the same order; 31120 Postgres, 31121 Redis, 31122 Kafka; 31130 Jaeger, 31131 OTLP; 31190 Vite.

**The page:** `/` (the board; `?window=<window>`, `?title=<titleId>` opens its panel, `?wall=1` fills the screen and changes the window every 15 s), `/sheets`, `/sheets/<kind>/<id>`, `/counting`, `/desks`. The last two are there only if `/api/meta` says so.

**`data-testid`s** are between the UI and QA. The UI may add more, not rename these. Numbers in `data-` attributes are plain digits.

| Where | |
|---|---|
| board | `tab-<window>`; `board` (with `data-window`, `data-revision`, `data-counted-up-to`, `data-start`, `data-loans`); `since`; `row-<titleId>` (with `data-rank`, `data-loans`; the same element for as long as the title is listed); `freshness` (with `data-state`, one of the four); `incomplete`; `late-note` |
| a title | `title-panel` (with `data-title`); `title-window-<window>`, `title-day-<id>` (with `data-rank`, `data-loans`, empty if null) |
| sheets | `sheet-<kind>-<id>` (in the list), `sheet` (the open one, with `data-kind`, `data-id`), both with `data-status`, `data-loans`, `data-later`; `sheet-status` (the words); `sheet-row-<titleId>` (with `data-rank`, `data-loans`); `sheet-csv` |
| counting room | `partition-<n>` (with `data-waiting`, `data-counted-up-to`); `repeats`, `set-aside`, `gaps` (with `data-count`) |
| the desks | `not-dueslip` (the banner); `lend-rate` (input), `lend-start`, `lend-stop`; `van-away`, `van-back`; `line-cut`, `line-reconnect`; `lose-count` (input), `lose-answers`; `requests-waiting` (with `data-count`); `compare`; `comparison` (with `data-id`, `data-status`); `comparison-<window>` (with `data-compared`, `data-not-listed`, `data-handed-in`, `data-counted`, `data-differ`) |
| everywhere | `behind-the-scenes` |

## The journeys against this

| Journey | Possible and observable through |
|---|---|
| J1 | `GET /v1/board/{window}?limit=1000`; the tables of loans by `title_id` on each shard; the `merged` fact; `row-…`, `data-revision`, `data-counted-up-to` |
| J2 | the board; `/v1/sheets` and `/v1/sheets/{kind}/{id}`: `loans`, `cameInLater`, `openUntilDay`; 422 with `refused` |
| J3 | `acceptedAt` against `countedUpTo`; `repeats.requests` in `/api/counting`; 401 |
| J4 | `start` of `last-60-minutes`; `since`, `row-…` |
| J5, J6 | `state`, `countedUpTo`; `freshness`; the truth against the board |
| J7 | `/api/demo/**`; 503 `not-recorded`; `requests.waiting`; `comparison` |
| J8 | `revision` in every answer; `freshness`; `/api/system/health`; `/v1/sheets` |

## Decided here (the plan left it open)

What a user notices:

- The network is on London's time, summer time included. The page writes times in the network's zone, whatever the browser's is.
- A window or sheet with missing loans says so (`incomplete`), on the board too. Nothing on screen ends that; it is for the office.
- An hour, day or month that has just closed is `open`; `open until` names the last day on which loans of it can come in. In spring's clock change that is once a day later.
- The page says `offline` after the first question that fails, and shows seconds rounded up.
- Comparing the books compares what was **handed in**, and says how much is still on its way.
- Equal counts have different ranks, in the order of their ids.
- A title nobody lent has a page that says 0; "not among the first 1,000" is said only when 1,000 are listed.
- After midnight, while counting is down, *Today* is still yesterday, with its date.
- Sheets as CSV carry kind, date and status in the file's name, and hold the listed titles only.
- A blocked desk is told that it is blocked, but only with its right pass.

What only builders notice: `first`, the 250 ms, the ten minutes, 20 places for the stand-in, one advisory lock per publication and not per life, set-aside loans kept as offsets and not copied, the memory fill in top-titles.

**Known limits.** Clocks further apart than 250 ms can make `countedUpTo` claim too much. A pass has no expiry. Sheets hold 1,000 titles. If Kafka loses the end of its log and new loans have already passed the old position when loan-counter looks, nothing notices.
