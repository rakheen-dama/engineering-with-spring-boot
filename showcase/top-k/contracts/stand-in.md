# The desks

Not part of Dueslip: `desks` plays forty branches and a van (`desk-01` to `desk-40`, `van-1`) and keeps **its own books**. It knows Dueslip only from outside: it hands in at the gateway with passes it makes itself, and reads the public board. Its buttons are `openapi/stand-in.yaml`, on only with `DEMO=true`.

## Lending

- 0 to 2,000 loans a second in all, spread over the 41. 0 after every start: nobody lends until somebody says so. Titles are the 600 of `data/opening.csv`, popular ones more often.
- Once a second each desk seals what it has lent since: a request of up to 500 loans with a UUID as its key, **written into the books before it is sent**. While a desk has a request waiting it seals nothing new and goes on collecting (more than 500: several requests). A sealed request is never changed.
- Each desk sends one request at a time, the oldest first.

| Answer | What a desk does |
|---|---|
| 202 | done: the request is settled |
| 400, 401, 403, 413, 415, 422 | never sent again as it is, nor split: it is `refused`, for the office. The stand-in's own never are |
| anything else, or none within 10 s | the same request with the same key, after 2 s, then 4, 8, 10, 10 … (`DESKS_RETRY_FIRST`, `DESKS_RETRY_MOST`) |

## The buttons

| | |
|---|---|
| the van out of reach | `van-1` lends on and sends nothing. Back: it hands in everything at once |
| cut the line | nobody sends anything; reconnect: all desks begin at the same moment, without their pause |
| lose the next answers | the next *n* answers that arrive with 202 are thrown away, as if the line had broken: the desk sends the request again after its pause. This is what makes repeats |

## The first loans

At the first start, about 30,000 loans lent from 6 days ago to **2 hours ago**, through the front door, whatever else is switched. `ready` once all of them have their 202. Once per database.

## Comparing the books

`POST /api/demo/comparison`: one at a time, 409 `comparison-running`.

1. Lending pauses. Requests that were sent and have no 202 are sent on until they do. After 60 s it gives up: `failed`, `unsettled` (also at once if the line is cut and there are some).
2. The last `acceptedAt` is noted. The board's *ever*, *today* and *this-month* are read (`limit=1000`) until all three have a later `countedUpTo`: 60 s at most, else `failed`, `not-counted-yet`.
3. **Compared once, with those answers.** Each of the 600 titles: the loans of settled requests in that window, by the bounds in the answer; for *ever* plus the opening figure. A title that isn't among the 1,000 can't be compared and is counted in `titlesNotListed`, unless fewer than 1,000 are listed: then the board says 0.
4. Lending goes on as before.

What was lent and never sent (the van's, or behind a cut line) is in neither: `toHandIn`. The page: "Desks handed in 48,213. Board counted 48,213. 0 titles differ." and, if there are some, "220 more loans are still to be handed in." *(Decided here: the plan says "lent"; with the van away that would never agree.)*
