# Rides

ride-service's rules. Everything that must never be wrong is decided here, in one database, by its clock (`clock_timestamp()`, read **after** the row lock is held). Test vectors: `vectors/rides.json`, `vectors/prices.json`.

| Setting | Value |
|---|---|
| a price is good for | 10 min |
| a search lasts (`match_by` − `requested_at`) | 60 s |
| an offer lasts, at most / at least | 10 s / 5 s |
| a driver who didn't answer rests | 2 min from the end of the offer; longer than a search |
| the sweep of overdue searches / of old prices | every 1 s / every hour |

## Tables

QA reads these; other columns are ride-service's own business.

| Table | Columns |
|---|---|
| `people` | `id`, `name`, `car`, `plate` (both null for a rider) |
| `fares` | `id`, `rider_id`, `pickup_lat`, `pickup_lng`, `dest_lat`, `dest_lng`, `metres`, `seconds`, `cents`, `expires_at` |
| `rides` | `id`, `fare_id` (unique), `rider_id`, `status`, `driver_id`, `cancelled_by` (`RIDER`, `DRIVER`), `requested_at`, `match_by`, `matched_at`, `picked_up_at`, `ended_at` |
| `offers` | `id`, `ride_id`, `driver_id`, `offered_at`, `expires_at`, `answered_at`, `outcome` (`ACCEPTED`, `DECLINED`, `WITHDRAWN`, or null: open, or ran out), and for display `region`, `shard`, `regions_asked`, `metres` |
| `drivers` | `driver_id`, `offer_id`, `offer_until`, `ride_id`, `version`: what each driver is doing |
| `outbox` | `events.md` |

Two partial unique indexes: `rides_one_active` on `rides (rider_id)` where the status is `MATCHING`, `MATCHED` or `PICKED_UP`; `rides_one_per_driver` on `rides (driver_id)` where it is `MATCHED` or `PICKED_UP` (the driver's row already sees to that; this one is the net below it).

**Locks: the ride's row first, the driver's second, always.** Requesting locks the fare and inserts; `back` and a late answer touch only the driver's row. So nothing here can deadlock. A lock that isn't there after 3 s is 503 `busy`.

## Fares

`cents = 200 + metres × 90 / 1000 + seconds × 20 / 60`, whole numbers, each part cut. Metres and seconds are the maps'; without them 503 `price-unavailable`, and nothing is written. Every estimate is a row of its own. **Prices that bought no ride are deleted a day after they ran out** (gap 13), 1,000 at a time.
Several copies of the service may do it at once.

## Requesting

`POST /api/rides {fareId}`, in one transaction:

1. Lock the fare's row. Not there, or somebody else's: 404. *(Ten requests for one fare now stand in line.)*
2. This fare has a ride: **200** with that ride, whatever has become of it, also when the price has run out since.
3. The price has run out: 409 `fare-expired`.
4. Insert the ride `MATCHING`, `ON CONFLICT DO NOTHING`. No row: this rider has a ride under way, 409 `ride-active` with its `rideId` (a second statement reads it; if it has just ended, insert once more).
5. Write `ride-requested` to the outbox. Commit. **201.**

Two different fares of one rider at the same moment: the second insert waits for the first transaction at the index, then finds the conflict. Exactly one 201, whatever the order (gap 3).

## Every step

Every step locks the ride first. "Again" is the same step repeated: it answers 200 and changes nothing, also no times. Somebody who is neither the ride's rider nor its driver gets 404.

| Step | Who | From | To | Again in | Else |
|---|---|---|---|---|---|
| cancel, `while: MATCHING` | rider | `MATCHING` | `CANCELLED` | `CANCELLED` | 409 `ride-changed` |
| cancel, `while: MATCHED` | rider, the ride's driver | `MATCHED` | `CANCELLED` | `CANCELLED` | 409 `ride-changed` |
| pickup | the ride's driver | `MATCHED` | `PICKED_UP` | `PICKED_UP` | 409 `ride-changed` |
| complete | the ride's driver | `PICKED_UP` | `COMPLETED` | `COMPLETED` | 409 `ride-changed` |
| accept | the driver who has the offer | `MATCHING` | `MATCHED` | the offer is `ACCEPTED` | below |
| the minute is over | the sweep, `give-up` | `MATCHING`, and `match_by` has come | `NO_DRIVERS` | – | nothing happens |

- **Cancel against accept, cancel against pickup** (gap 4): whoever has the ride's row first wins, the other one gets 409 `ride-changed` with the `rideStatus` it has now. The `while` is what makes "exactly one wins" true: without it, a cancellation of the search that comes
  just after an acceptance would cancel the match. *(Decided here.)*
- **Cancelling a search** sets an open offer to `WITHDRAWN` (with `answered_at`, as every outcome) and empties its driver's row if it still holds that offer: they can be asked at once. Event `CANCELLED`.
- **Cancelling a match, and completing** free the driver (`ride_id` null, `version` + 1, event on `uber.drivers`), only if `ride_id` is still this ride: a `complete` said twice doesn't free them from their next one.
- `driver_id` stays on a ride that was cancelled after the match, so its driver can still read it. `ended_at` is set by the last step.

## The minute is over

Every second: `UPDATE rides SET status = 'NO_DRIVERS', ended_at = … WHERE status = 'MATCHING' AND match_by <= clock_timestamp()`, 100 at a time, on rows picked with `FOR UPDATE SKIP LOCKED`, each with its event `NO_DRIVERS` (gap 1). `POST /internal/rides/{rideId}/give-up` is the same for one
ride: before `match_by` it changes nothing, whatever matching-service's clock says.

**No grace period is needed.** An offer never ends after `match_by`, so once that has come nobody can accept any more. An acceptance that got the lock a moment before stands: the sweep skips the locked row, and next time it is `MATCHED`.

## Making an offer

`PUT /internal/rides/{rideId}/offers/{offerId} {driverId, search?}`. In this order, with the ride locked:

1. No such ride: 404. This `offerId` is there already: 200, how it stands now (`outcome`, `over`), nothing changes.
2. The ride isn't `MATCHING`: 409 `ride-closed`.
3. Another offer of this ride is open (`outcome` null and `expires_at` in the future): 409 `offer-open`. *(Decided here: "never two at once" holds even if a search goes wrong.)*
4. Less than 5 s until `match_by`: 409 `too-late` (gap 5). Otherwise the window is what is left, 10 s at most.
5. Take the driver's row, in one statement: they have a car, `ride_id` is null, and `offer_until` is null or more than 2 min ago. Otherwise 409 `driver-busy`.
6. Write the offer, `expires_at` = the row's `offer_until`. 200.

`offer_id` in the driver's row is a **lease**: nobody has to end it, its time passes. **An answer empties the row**, so an offer that is still in it after its end is one that nobody answered: that is the rest. `POST /internal/drivers/taken` returns, of the ids asked (400 at most), those that step 5 would refuse now.

## Answering

`PUT /api/driver/offers/{offerId} {answer}`. An offer that isn't the caller's: 404. With the ride locked:

**`ACCEPT`**, in this order: the offer is `ACCEPTED` already: 200. The ride isn't `MATCHING`: 409 `ride-closed`. The offer has an outcome or has ended: 409 `offer-over`. The driver is on another ride: 409 `driver-busy`. Otherwise the driver's row gets the ride (`offer_id`, `offer_until` null, `version` + 1), the ride is
`MATCHED`, the offer `ACCEPTED`; events `MATCHED` and the driver's. All of it or nothing.

**`DECLINE`**: `outcome` null, also after its end: `DECLINED`, the driver's row is emptied, event `DECLINED`. Any other outcome: nothing changes. Always 200.

**Any answer ends the rest**, one that is refused too: the driver's row is emptied if it still holds this offer, in a transaction of its own after the refusal. If it holds a newer offer, or none, nothing happens.

Both answer with how the driver stands now (`DriverNow`), so a phone that said no after a yes whose answer got lost sees the ride it has.

## Withdrawing

`POST /internal/rides/{rideId}/offers/{offerId}/withdraw`, when the push failed (gap 6). With the ride locked: `outcome` null: `WITHDRAWN`, and the driver's row is emptied if it holds this offer, **also after the offer's end**: nobody rests for a push that never came. Any other outcome stays. The answer says which.

The push may have arrived all the same. An acceptance that has the ride's row first stands, and the withdrawal's answer says `ACCEPTED`; one that comes second is 409 `offer-over`.

## I'm back

`POST /api/driver/back`: empties the driver's row only `WHERE offer_until <= clock_timestamp()`, so it never ends an offer that is open, and writes the driver's state to the outbox once more with the version it has. May be repeated.
