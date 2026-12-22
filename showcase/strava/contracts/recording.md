# Recording and saving

For the two phones (the page, and the companions) and for activity-service. The phone's copy is the record until the server has answered 200.

## Points

Everywhere in this API points are **columns**, `{"lat": [...], "lon": [...], "at": [...]}`, all of the same length: degrees, and **milliseconds since 1970** by the phone's clock. Live points have `seq` too.
All other times are ISO 8601 in UTC, to the millisecond at most; anything finer is cut off.

## The recorder

- **The id** is a UUIDv7 made at the start: its first 48 bits are the start in milliseconds.
- **A position** is taken when it comes: rounded to **six decimals** (`Math.round(x * 1e6) / 1e6`) before anything else, so phone and server compute the same distance. Its time is the position's own `timestamp`, cut to the millisecond.
- **Dropped:** a position while paused; one that isn't later than the last point, or is earlier than the last button press; one less than **1 s** after the last point taken. Nothing else is thinned out.
- **A button** is pressed at `max(now, the last entry's time)`: a clock that was set back can't turn the order round. Buttons do nothing where they mean nothing (pause while paused).
- **A position error** is passing: the recorder goes on, and says "no position right now" until one comes.
- **At 50,000 points or 999 state changes** the recorder finishes the activity by itself and says so.
- The page's simulated course (only with `meta.demo`) feeds the same recorder, every 2 s, at 8 m/s for a ride and 3 m/s for a run.

## The journal

Button presses are written at once. Points wait in memory and are written with the first point that comes **8 s or more** after the last write, a button's included: with a position every 2 s a crash costs less than the
last 10 s. *(Decided here: the lesson waits 10 s and then for the next point, so up to 12.)* A write counts only when it is durable (the page: IndexedDB with
`durability: "strict"`; Java: `FileChannel.force`). If the phone can't write the start, nothing has started.

After a crash the recording is found again and goes on **in the state it had**: recording, or paused. A journal that can't be read is put aside, never deleted.

**The page's journal** (QA reads it): IndexedDB database `fellmark`, version 1.

| Store | Key | Value |
|---|---|---|
| `recordings` | `activityId` | `{activityId, athleteId, type, share, status, refusal}`; `status`: `recording`, `finished`, `refused`; `refusal`: the problem the server answered, or null |
| `entries` | auto-increment; index `activityId` | `{activityId, states, points}`: what one write added |

One tab records at a time: Web Lock `fellmark-recorder`. The others say so, and show nothing to press. **Saving goes on in the tab with the lock**, as the recording's athlete (`X-Acting-As` = `athleteId`), whoever is chosen in the switcher.

## Figures

`vectors/figures.json`; computed by the phone while recording and by activity-service at completion.

- Each `STARTED` opens a part, up to the next state change (or now). **Moving time** is the sum of the parts, then cut to whole seconds; **elapsed** is from the first `STARTED` to the end (or now), cut the same way.
- **Distance** joins neighbouring points of the *same* part, both ends of the part included: great circles (haversine, radius 6,371,008.8 m), added up, then rounded to whole metres (`Math.round`). What lies between two parts doesn't count.

## The outline

At most 64 points of the route, chosen by activity-service at completion and kept with the activity. For a route of `n` points: all of them if `n ≤ 64`; else the points at
`floor(i × (n − 1) / 63)` for `i` = 0 … 63, in whole numbers (`vectors/outline.json`). So the first and the last are always in it. It is one line, also across a pause: the full route knows better.

## Saving

| | Request | Answer |
|---|---|---|
| 1 | `PUT /api/athletes/{me}/activities/{id}/points/{first}`: 1 to 5,000 points, of which the first has position `first` in the recording. Both phones send 1,000 | 204 |
| 2 | `PUT /api/athletes/{me}/activities/{id}`: type, all states, how many points there are | 200 with the activity; or 409 `points-missing` with `missingFrom`, the first position the server doesn't have: nothing was saved |

- **Every request may be repeated, in any order.** A position counts once; the chunk with the lower `first` wins, and of two with the same `first` the one that came first. Only the first `points` positions are used (`vectors/saving.json`).
- **Completing again** is 200 with the activity as it is now, whatever the body says. `state: DELETED`: the athlete has deleted it since, and it stays deleted. Both mean: the phone may forget its copy.
- Points for an activity that is complete or deleted: 204, and nothing happens.
- Until it is complete nobody sees it: `GET` is 404. An upload nobody went on with for 30 days is forgotten; the phone then hears `missingFrom: 0`.
- Completion is one transaction on the athlete's shard: figures, outline, route, state, event.

**What is refused** with 400 (`vectors/saving.json`, `refused` and `dates`), and then nothing of that request is kept:

| What | Where it is checked |
|---|---|
| a time more than 10 minutes ahead of the server or more than 365 days back: of any point, any state change, and the one in the id | each request, for what it carries |
| an id that isn't a UUIDv7 | both |
| points that aren't each later than the one before; columns of different lengths; positions that aren't | each chunk; the order again over the whole route, at completion |
| `first` + points over 50,000; `points` over 50,000 | both |
| points before the first or after the last state change | completion |
| states that don't begin with `STARTED`, don't end with `COMPLETE`, go back in time, or are more than 1,000 | completion |

Bodies: 512 KB for points, 64 KB for anything else (413). A body that doesn't say its length: 411.

### Answers

`vectors/saving.json`, `answers`. The same for both phones:

- **2xx:** go on. **409 `points-missing`:** send again from `missingFrom`, at most 4 rounds, then as "again".
- **Again:** no answer, 401, 408, 429, 5xx, any 4xx without a `code`. A request is tried 4 times, given up after 15 s each (companions: 10 s), with pauses of 500 ms, 1 s, 2 s, each between half and all of it at random; then from the start of what is missing every 5 s, and at once on the browser's `online` event.
- **Stop:** every other 4xx **whose body has a `code`**: all of Fellmark's have one. A 4xx without it comes from somewhere between (a hotel's sign-in page, a company's proxy) and is "again". The phone marks the recording `refused`, shows `detail` and the `errors`, sends nothing more for it, **keeps the copy**, and offers it as a file. Other recordings go on.

**The file:** `fellmark-<activityId>.json`, as in `examples/recording-file.json`.
