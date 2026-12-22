# Following live

Times in `points.at` are milliseconds by the phone's clock; `heardAt` and `serverTime` are the server's.

## What a phone sends

`POST /api/athletes/{me}/live`, only if the athlete shares this activity. Best effort: the recording never waits for it.

- **When:** at once with every point and every button; and when nothing was sent for **5 s** (a pause, no position), an update without points, so that friends
  see the difference between a pause and no signal.
- **One at a time,** given up after 2 s, never repeated as such. While one is on its way the next waits, and only the newest figures go.
- **Which points:** all recorded since the last update that was answered 2xx, the newest 100 at most. So what a hole in the network swallowed comes
  with the first update after it. *(Decided here: the lesson drops them, and friends would see a straight line.)*
- `state`: `RECORDING`, `PAUSED`, or `FINISHED` with the last one. `seq`: the point's place in the recording, from 0. Distance and time: what the phone shows (recording.md, "Figures").
- **The end is told again.** If `FINISHED` wasn't answered 2xx (finished without a network, or the phone doesn't know: it was opened again since), the phone sends it once more right after the activity is saved, if it ended less than
  **1 h** ago: as long as a session lasts. Otherwise friends would read "no signal" until it expires. *(Decided here.)*
- **The athlete reads "friends can't see you right now"** from an update that failed until one that went through.

400 if: more than 100 points, a `seq` of 50,000 or more (no recording is longer), columns of different lengths, a position that isn't one, a negative number, an id that isn't a UUIDv7 or whose time is more than 10 minutes ahead (it would
keep every later activity out).

## The cursor

`GET /api/athletes/{id}/live?activity=&since=`. The cursor is the pair (`activityId`, `next`) of the last answer; the first poll has neither. The server numbers points in the order they **arrive**:

- a point comes exactly once, also one that was overtaken on its way; `points` are in arrival order, so sort them by `at`;
- another `activityId` than the cursor's: the friend has started something new, and the answer begins at its start. Forget the old points;
- `next` is only for giving back. Numbers never repeat, also when Redis lost its memory.

Test vectors: `vectors/live.json`. 404 `not-live`: not out, or not friends; the answer doesn't say which. 503 `being-rebuilt`, `live-unavailable`: keep what is on the screen and poll on.

**The page polls every 2 s,** one at a time, each given up after 4 s.

## Playback

The marker is drawn where the friend was **10 s ago**. Test vectors: `vectors/playback.json`.

- *Now* is the server's: `serverTime` of the last answer plus the time since it came (`performance.now()`), so a viewer's wrong clock does no harm.
- *shown* = now − 10 s. Between the last point at or before *shown* and the first after it, the marker is on the straight line between the two, by time. No later point: it stands on the last. No earlier one: nothing is drawn.
- What was drawn isn't drawn again: a point older than the one last used is ignored by the marker (it may still join the line behind it).
- Why 10 s: 5 s between two points of a run, 2 s until the next poll, and the two requests.

**"No signal since 14:02"** while `serverTime − heardAt` is over **10 s** and the state isn't `FINISHED`; the time is `heardAt` in the viewer's time zone. `PAUSED` and `FINISHED` are said as such.

Known limits: a friend's phone whose clock is off by more than a few seconds is drawn too early or too late. After a pause the marker glides from where it stood to where it went on.
