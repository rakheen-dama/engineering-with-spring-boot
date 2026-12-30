# Redis

Three independent servers, shards 0, 1 and 2 in the order of `REDIS_NODES`. Nothing on disk, `noeviction`. User `location` may touch `geo:*` and use no `@admin` or `@dangerous` command (no `KEYS`, `INFO`, `FLUSHALL`). Everything here comes back with the next pings. Scripts begin with `#!lua` and name all their keys.

**The service starts while any server is away** (gap 10), not ready, and connects when it comes. Every command gives up after 1 s, and at once while the server isn't connected. A lost connection is tried again at least every second (Lettuce's own pause grows to 30 s, which would break J6). One log line per server when it goes, one when it is back.
`Regions` unpacks H3's native library at the start.

## Regions and shards

A region is the H3 cell of **resolution 5** a place is in, about 250 km². A region's drivers are on one server: shard = the first 8 bytes of `MD5(region)`, as an unsigned number, modulo 3. What is known about one driver is on shard `MD5(driverId)`, by the same rule. A search asks **every region its circle touches**, each server once. Test vectors: `vectors/regions.json`.

## Keys

| Key | On | What | Expires |
|---|---|---|---|
| `geo:driver:<driver>` | the driver's shard | hash: `session`, `seq`, `lat`, `lng`, `region`, `at` (ms of the last ping), `ended` (the last session that went off duty), `left` (the region it was in, so that `off` said again returns it), `busy` (1 or 0), `version` | 24 h after the last ping or event |
| `geo:region:<region>:positions` | the region's shard | GEO: free drivers | 10 min after the last ping there |
| `geo:region:<region>:seen` | the region's shard | sorted set: the same drivers, scored by when they were last seen (ms) | the same |
| `geo:gone:<driver>` | the shard of the region they were in | the session that went off duty | 30 s |

A region's two keys always hold the same drivers. `now` is the service's clock.

## Scripts

A ping is three steps on up to three servers, not one transaction. If one gets lost, the ping answers 503 and the phone sends the next after 2 s.

| Script, keys | Promise |
|---|---|
| `ping` (driver) | Nothing, and an empty answer, if the session is `ended`, or is the known one and `seq` isn't higher. Otherwise writes session, seq, place, region, `at`, and returns the region before and `busy` |
| `index` (positions, seen, gone) | Puts the driver there with `at`. Nothing if `geo:gone:<driver>` names this session, or if they are there with a later time |
| `remove` (positions, seen) | Takes the driver out **if they were last seen there before** the time given; with no time, always |
| `busy` (driver) | Nothing if the event's version is lower than the known one. Otherwise writes `busy`, `version`; returns region, place, `at`, session. The same version again does the same again: the first time may have failed after this script |
| `off` (driver) | Sets `ended` to the session. If it is the known session, or none is known: deletes place, region and `at`, and returns the region |
| `gone` (positions, seen, gone) | Takes the driver out, and sets `geo:gone:<driver>` to the session for 30 s |
| `search` (positions and seen of each region on this server) | First takes out everybody last seen more than **30 s** ago; then the nearest, up to the limit, with metres, place and last seen |

**A ping:** `ping`; if the driver isn't busy, `index` in the new region; then, if the region has changed or they are busy, `remove` in the region before, with this ping's `at`. In that order: for a moment they are in two regions (a search counts them once, by the later time), never in none.

**An event of `uber.drivers`:** `busy`; on a ride: `remove` without a time; free again: `index` with what the hash says, so they are found at once and not with their next ping. No region known (off duty, or never seen): nothing more.

**Off duty:** `off`, then `gone` if there was a region. Test vectors: `vectors/positions.json`.

| Race | What happens |
|---|---|
| a ping that was overtaken by a newer one | `ping` refuses it. If they overtake each other later: `index` and `remove` go by time |
| **a late ping after going off duty** | its `ping` comes after `off`: the session is `ended`, refused, whatever its `seq`. Its `ping` came before `off`: `off` returns the region it named, and `gone` stops its `index` there, or takes it out |
| going on duty again at once | a new session: neither mark is about it |
| an `off-duty` of an older session, or said twice | `ended` is set, nothing else: the known session is another one, or has no region |
| a ping against "on a ride" | the ping's `index` may come last: the driver is on the map for up to one ping, and an offer is refused with `driver-busy` |
| a ping against "free again" | the ping's `remove` finds them there with its own time, and leaves them |

After Redis has forgotten everything, any ping is taken; who is on a ride looks free until their next event, and `taken` keeps them out of batches.

## Reading

- `GET /internal/drivers/nearby`: radius 1 to 50,000 m, limit 1 to 1,000. Any server that is needed and doesn't answer: 503 `positions-unavailable`, never a shorter list.
- `GET /internal/drivers/{driverId}/position`: from the hash, also on a ride. Never seen, forgotten or off duty: 200 with null. `seenAt` says how old it is.
- `GET /api/dispatch/drivers`: a search with places, and the border of each region it asked.
