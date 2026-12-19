# Positions

Where somebody stopped in a clip: one position per person and clip. `vectors/positions.json` has the cases below as data.

**Two numbers decide which report counts, never the time it arrives.**
- `viewing`: from the server (`POST …/viewings`), larger than every one before it. A page asks for one each time it opens a clip.
- `order`: 1, 2, 3 … within the viewing, counted by the page. A report that gets no answer isn't sent again; the next one says more.

A report `(viewing, order)` is compared with what is stored:

| Report | Result | Then |
|---|---|---|
| nothing stored | `saved` | |
| a larger viewing, any order | `saved` | another device has taken over |
| the same viewing, a larger order | `saved` | jumping back counts: the position itself is never compared |
| the same viewing, the same or a smaller order | `late` | nothing changes; the page does nothing |
| a smaller viewing | `superseded` | nothing changes. The page pauses, says "You carried on on another device", sends no more reports, and offers "Go on here at 1:11" (the `position` in the answer), which starts a new viewing and plays from that answer's `startAt`: the other device may have gone on since |

- **Opening a clip changes nothing.** A new viewing counts from its first report. So a page that is merely opened doesn't stop the
  other device.
- The page reports every 5 s while playing, at each pause, jump and end, and when it is hidden or closed (`fetch` with `keepalive`).
- **Cut to the clip's length.** The clip must be `ready`, else 404 (for its maker too).
- **Worth picking up:** from 3 s in up to 5 s before the end. `positions` lists only those; `startAt` is 0 for the others, so a clip
  seen to the end begins again.
- A page that got no viewing number (503) plays from the start, shows "Your position isn't being saved right now", and asks again every 10 s.

**Where it is kept.** Redis first, Postgres within 5 s (a flush every 5 s, 500 rows a statement). Both compare `(viewing, order)`
the same way, in one step, as numbers. Redis without the position: it is loaded from Postgres first, so after Redis lost
everything a late report still can't win. A position Postgres doesn't have yet has no TTL; one it has, has.

`GET /api/positions` takes the rows from Postgres and, for each, Redis's if that is newer: a first position can be 5 s
late there, later ones aren't.

**Without Redis:** reports 503 `positions-unavailable`; `viewings` and `positions` answer from Postgres, at most the last 5 s behind.
**Without Postgres:** reports are saved as long as Redis has that position and the clip; no new viewing numbers.
