# Redis

One server, nothing on disk, `noeviction`. User `live` may touch `live:*`, user `leaderboard` `board:*`; neither may use an `@admin` or
`@dangerous` command (no `KEYS`, `INFO`, `FLUSHALL`). Everything here can be made again. Scripts begin with `#!lua` and name all their keys.

**Both services start without Redis,** not ready, and connect when it comes. Every command gives up after 1 s. A lost connection is tried again at
least every second (Lettuce's own pause grows to 30 s, which would break J5). One log line when Redis goes, one when it is back.

## `live:*`

| Key | What | Expires |
|---|---|---|
| `live:session:<athlete>` | hash: `activity`, `type`, `state`, `distance`, `moving`, `arrivals` (the last arrival number), `heard` (ms, Redis's `TIME`, at every update that was taken) | 1 h after the last update; 5 min once `FINISHED` |
| `live:points:<athlete>` | sorted set: `<seq>\|<lat>\|<lon>\|<at in ms>`, scored by arrival number | with the session |
| `live:friends:<athlete>` | hash: `<friend>` → `<version>:<1 or 0>`, what this athlete says about that friend | never |
| `live:friends-copied` | there: the copy is whole | never |
| `live:friends-copying` | the token of whoever is copying now | 60 s |

**An update** (`vectors/live.json`): as the lesson's `live-add.lua`, plus `heard`. A new session's `arrivals` start at the time in microseconds. An update of
an activity whose id sorts before the session's is ignored. A session holds at most 50,000 points: what comes after that is left out, the rest of the update counts. Without a limit one
athlete could fill the Redis that everybody's boards are in.

**A poll** is one script on five keys: the marker, what each of the two says about the other, the session, the points. In this order:

1. the athlete polls themself → on to 4;
2. `live:friends-copied` isn't there → `being-rebuilt` (503), whoever asks;
3. not both say `:1` → `not-live` (404);
4. no session → `not-live` (404);
5. the session, the points after the cursor, `heard` and the time now.

`GET /api/live` asks the same of everybody the caller says yes to, and leaves out those who aren't out.

**The copy of the friendships.**
- *The listener* writes every event: only if its version is higher than the one there.
- *Every 2 s*: is `live:friends-copied` there? If not: `SET live:friends-copying <random token> NX PX 60000`. If that fails, somebody else is at it. Then read the
  topic from its first event to where it ends now (30 s at most), write the newest of each pair by the same rule, and at the end, **in one script**:
  set `live:friends-copied` and delete the token, only if `live:friends-copying` still holds **our** token.
- If Redis lost its memory in between, the token is gone, nothing is marked, and the next look starts again.

## `board:*`

| Key | What | Expires |
|---|---|---|
| `board:total:<type>:<region>` | sorted set: athletes by metres, all time. `<region>` is `world` or a country | never |
| `board:day:<type>:<region>:<yyyy-MM-dd>` | the same for one UTC day | 32 days after that day began |
| `board:merged:<type>:<region>:<yyyy-MM-dd>:<7 or 30>` | the last 7 or 30 day boards up to that day, added up | 5 s |
| `board:built` | there: every board is whole | never |
| `board:building` | the token of the rebuild that is going on | never |

**Reading** is one script: no `board:built` → `being-rebuilt` (503). Else the first `limit` and the caller's own place, from the same board, and for a merged one its
age (5,000 ms minus `PTTL`). If the merged board isn't there, the script merges it first, so of many readers one does the work.

**An event** is one Postgres transaction: the shared rebuild lock, the athlete's lock, save the effort if its version is higher, compute the athlete's totals again from
`efforts` (for the board it was on before and the one it is on now), write them to Redis, commit. Boards are written before the commit, as in the lesson. 0 metres: off the board.

**The rebuild.** Every 2 s: is `board:built` there? If not, in one transaction:
1. `pg_advisory_xact_lock(hashtext('leaderboard-rebuild'))`, which every event takes shared; give up after 10 s and look again later. Look again at `board:built`.
2. `SET board:building <random token>`.
3. Write every total, and every day board of the last 31 days, from `efforts`.
4. One script: set `board:built` and delete the token, only if `board:building` still holds **our** token. Otherwise Redis restarted meanwhile: the next look starts again.
