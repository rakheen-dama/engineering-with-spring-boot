# Redis

top-titles' alone: the newest snapshots, shared by all its instances. One server, nothing on disk, `noeviction`. User `titles` may touch `top:*` and use no `@admin` or `@dangerous` command (no `KEYS`, `INFO`, `FLUSHALL`). Everything here is in the topic too. Scripts begin with `#!lua` and name all their keys. Test vectors: `vectors/redis.json`.

A command gives up after 500 ms, and at once while the server isn't connected: nothing queues. A lost connection is tried again at least every second. One log line when Redis goes, one when it is back.

## Keys

| Key | What |
|---|---|
| `top:<the record's key>`, for example `top:board:today`, `top:sheet:day:2026-12-29`, `top:sheets`, `top:counting` | hash: `revision` (decimal text), `json` (the record's value as it came) |
| `top:full` | the marker: `1` while everything the topic held has been written here |
| `top:fill:<uuid>` | a fill is under way; expires after 60 s |

Nothing else expires: old figures are served, with their time.

## Scripts

| Script, keys | Promise |
|---|---|
| `keep` (the key; revision, json) | Writes both if the key isn't there or its revision is **lower**, compared as numbers. Otherwise nothing (gap 5) |
| `drop` (the key; revision) | A tombstone: deletes the key if its revision is not higher |
| `begin` (`top:fill:<uuid>`) | Sets it, for 60 s |
| `finish` (`top:fill:<uuid>`, `top:full`) | If the fill is still there: deletes it, sets the marker, answers 1. Otherwise 0: Redis has lost its memory meanwhile, and what was written before that is gone |

## Filling

At the start, and whenever the marker is missing or a write has failed:

1. Read the topic from its beginning to the end it had when the reading began, and keep **in memory** the record with the highest revision for each key (tombstones too). Nothing goes to Redis yet, so nobody ever sees an old one go by.
2. `begin`; `keep` or `drop` for each; `finish`. An answer of 0, or any failure: from 1 again, a second later, for ever.
3. Go on reading: every new record is a `keep` or a `drop` at once.

Every instance looks for the marker once a second (gap 16). A failed write means a new fill once Redis answers: what came meanwhile isn't kept aside. The topic isn't there yet, or empty: no marker, and again a second later. **The topic holds figures if it has at least one `board:` record.**

**Ready:** Redis answers and `top:full` is there. So top-titles stays ready while figures are old and while Kafka is away.

## Reading

| Answer | Reads |
|---|---|
| a board | `HGET top:board:<window> json`: one read |
| the list of sheets | `HGET top:sheets json` |
| a sheet | `top:sheets` and `top:sheet:<kind>:<id>`, sent together. Not in the list: 404 `not-found`. In the list and not there: 503. The list names this sheet's very `revision`: answer the list's `countedUpTo` and `computedAt`; otherwise the sheet's own |
| a title | the four boards and the list together, then the seven latest days in the list, together |
| the counting room | `HGET top:counting json` |

A key that is missing, no answer within 500 ms, or no connection: 503 `figures-unavailable`. Never an empty board. The marker isn't asked for when reading: a key that is there is right by itself.

`state` for a sheet, the list, a title and the counting room goes by the same two times as for a board (`freshness.md`): the list's for the first three.
