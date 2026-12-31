# Windows

Every window is `[start, end)`: the start belongs to it, the end doesn't. A loan counts where **it was lent** (`loanedAt`), never where it arrived. Test vectors: `vectors/windows.json`.

## The network's time

`NETWORK_TIME_ZONE` (local: `Europe/London`, *decided here*) is loan-counter's setting and nobody else's: every record it publishes says its `zone`, and carries the bounds as instants. The page writes all times in that zone, not in the browser's.

- **Whole hours from UTC only.** loan-counter doesn't start with a zone that has had another offset since 2020 or will have one by its present rules (Kolkata, Adelaide), or with one it doesn't know. So an hour begins at the same moment everywhere, and hours are UTC's.
- **Never changed with data in the shards** (`shard_identity`).
- **A day begins at its first moment** in the zone: midnight, or 01:00 where the clocks go forward at midnight, or the first of two midnights. `LocalDate.atStartOfDay(zone)` does that. It lasts 23, 24 or 25 hours. A month begins with its first day.

## The board

What is under way, at the moment `now` of a publication (`computedAt`):

| Window | Start | End |
|---|---|---|
| `last-60-minutes` | the minute of `now`, less 59 minutes | the end of the minute of `now` |
| `today` | the first moment of the day | the first moment of the next |
| `this-month` | the first moment of the month | the first moment of the next |
| `ever` | null | null |

**The last 60 minutes are 60 whole minutes, and the one under way is the last of them:** at 14:07:42 they are 13:08 to 14:07, "since 13:08". At 14:08:00 the minute 13:08 leaves and 14:08 comes in. So the board covers between 59 and 60 minutes of time.

A loan dated up to a minute ahead (`openapi/handing-in.yaml`) waits: it is in *ever* at once, and in the others when its minute, day or month begins.

**The window moves with the clock, not with the loans.** Is counting behind, the last 60 minutes look emptier than they were; the freshness line says so. Has it stopped, the board keeps the bounds it had: after midnight *Today* is still yesterday, and the page writes the date that its `start` says.

## The sheets

What is over. Listed are the last **24** full hours, **8** full days and **2** full months, the latest first. A sheet is there from the first publication after its end, also with no loans.

| Kind | Id | For example |
|---|---|---|
| `hour` | its start in UTC, to the hour | `2026-12-30T13Z` |
| `day` | the date in the network's zone | `2026-12-29` |
| `month` | year and month in the network's zone | `2026-11` |

- **Came in later** (`cameInLater`): the loans of a sheet whose `receivedAt`, loan-ingest's time, is not before the sheet's end. They are part of `loans`.
- **Open until** (`openUntil`): end + 7 × 24 hours. Until then a loan of this sheet can still be handed in. `openUntilDay` is the date, in the network's zone, of the last moment before it: for 18 December it is 25 December. *(In the week in which the clocks go forward it is the 8th day after, because loans really are taken for an hour of it.)*
- **Final** once `countedUpTo` is 5 minutes past `openUntil`: 5 minutes for a request that was read just before it and for the clocks. With 8 days listed, the oldest one shows it. A gap makes it `incomplete` instead (`counting.md`, "Status").
- A late loan for an hour that isn't listed any more still counts in its day, month and *ever*.

## The two ends of a loan's time

By loan-ingest's clock when it has read the request (`receivedAt`), both cut to the millisecond first: older than 7 × 24 hours is `too-old`, more than 60 s ahead is `clock-ahead`. Exactly 7 days and exactly 60 s are taken. Test vectors: `vectors/handing-in.json`.
