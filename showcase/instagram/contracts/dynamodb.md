# DynamoDB

Each service has its own access key, and DynamoDB Local (without `-sharedDb`) its own tables for each: nobody can read another's. In production IAM does this. Region `eu-west-1`, on demand. Times are numbers: milliseconds since 1970, except `expires_at` (seconds, as DynamoDB's TTL wants them). Names are fixed here; QA reads them.

**Every service makes its tables itself,** in the background, again every 2 s until DynamoDB answers, and starts without them (gap 6). It is ready once they are there. A table that exists is left alone, its stream too.

**Calls:** 1 s to connect, 1 s a try, 3 s in all, then 503 `database-unavailable`; never a 500. Reads are consistent where this page says so; indexes can't be.

**The TTL is switched on** for `expires_at` by whoever makes the table, also on a table that is there already; without that the tables, and every clearing out, grow for ever. Refused, or still being switched off: looked at again every 2 s. **It only tidies up.** DynamoDB may take days, so nobody relies on a row being gone.

## post-service, key `postservice`

### `posts`

| | |
|---|---|
| Key | `post_id` (S): a UUIDv7, so ids sort by time |
| Attributes | `author_id`, `caption`, `kind` (`photo`, `video`), `media` (S: the JSON of `schemas/ready.schema.json`'s `media`), `draft_id`, `traceparent` |
| Index `by-author` | `author_id`, `post_id`; keys only |
| Stream | `NEW_IMAGE`. Posts never change and are never deleted, so every record is an `INSERT` |

`createdAt` is the time in the id. An author's posts: `by-author`, newest first, `post_id < :before` for the next page. How many they have: the same query with `Select=COUNT`, `Limit` 1,000.

### `drafts`

| | |
|---|---|
| Key | `draft_id` (S) |
| Attributes | `owner_id`, `draft_status`, `open_status`, `kind`, `caption`, `size_bytes`, `fingerprint`, `upload_id`, `parts_reported` (NS), `created_at`, `changed_at`, `uploaded_at`, `closed_at`, `version`, `runs`, `run_ids` (SS), `reason`, `refusal_text`, `post_id`, `expires_at` |
| Index `by-owner` | `owner_id`, `created_at`; all attributes. The list: of the last 60 days, those that are shown; the newest 50 and every `uploading` one |
| Index `by-open` | `open_status`, `changed_at`; all attributes. Sparse |

`open_status` is there only while somebody has to look after the draft: it equals `draft_status` from `opening` to `processing`, and `discarded` until the parts are gone from storage. Closing a draft removes it, and sets `expires_at` if it was refused or discarded; a posted draft stays for good (`drafts.md`). Every move writes `draft_status`, `open_status`, `changed_at` and `version + 1` together.

| Move (`drafts.md`) | Write | Condition |
|---|---|---|
| announce | put | `attribute_not_exists(draft_id)` |
| opened | `SET upload_id` | `draft_status = opening` |
| a sign of life | `SET changed_at`; a report also `ADD parts_reported`, `version + 1` | `draft_status = uploading` |
| finish | | `draft_status = uploading` |
| stored | `SET uploaded_at` | `draft_status = finishing` |
| start | `SET uploaded_at` if there is none; `ADD runs 1, run_ids {:run}` | `draft_status IN (finishing, uploaded, processing) AND NOT contains(run_ids, :run)`. Failed: a consistent read tells "the same run again" from "no" |
| **ready** | the transaction below | |
| refuse | `SET reason, refusal_text, closed_at, expires_at REMOVE open_status` | `draft_status = processing` |
| give up | the same | `draft_status = finishing AND changed_at = :asRead` |
| discard | `SET closed_at` | `draft_status IN (uploading, refused)` |
| abandon | `SET closed_at` | `draft_status = uploading AND changed_at = :asRead` |
| parts are gone | `SET expires_at REMOVE open_status` | `draft_status = discarded` |
| never opened | delete | `draft_status = opening AND changed_at = :asRead` |

**The one transaction,** `TransactWriteItems`, in this order, so that the first reason is the draft's:

```
1  Update drafts {draft_id}   SET draft_status = posted, post_id = :postId, changed_at = :now, closed_at = :now, version = version + 1
                              REMOVE open_status
                              ConditionExpression  draft_status = processing
2  Put    posts  {post_id: :postId, author_id, caption, kind, media, draft_id, traceparent}
                              ConditionExpression  attribute_not_exists(post_id)
```

`author_id`, `caption` and `kind` come from the draft (read before; they never change), never from the run.

## follow-service, key `followservice`

### `follows`

| | |
|---|---|
| Key | `follower_id`, `followee_id` |
| Attributes | `followed_at`, `traceparent` |
| Index `by-followee` | `followee_id`, `follower_id`; keys only |
| Stream | `NEW_IMAGE`. `INSERT` is a follow, `REMOVE` an unfollow (its keys are enough) |

### `accounts`

| | |
|---|---|
| Key | `user_id` |
| Attributes | `name`, `followers`, `following`, `celebrity` (`yes`, or not there), `listed` (`yes`, or not there) |
| Index `celebrities` | `celebrity`, `user_id`; keys only. Sparse |
| Index `listed` | `listed`, `user_id`; all attributes. Sparse: whom the People page shows |

**Follow,** one transaction:

```
1  Put    follows  {follower_id, followee_id}   ConditionExpression  attribute_not_exists(follower_id)     failed: they follow already, 200
2  Update accounts {followee}  ADD followers 1   ConditionExpression  attribute_exists(user_id)             failed: 404 not-found
3  Update accounts {follower}  ADD following 1   ConditionExpression  attribute_exists(user_id)             failed: 401 person-unknown
```

Then, **also when they followed already**, read the followee's account consistently: `followers` at or over `POPULAR_FROM` and no flag: `SET celebrity = yes`. (The service may have died between the two; whoever follows next mends it.) The flag is never taken back: the posts made since were copied to nobody.

**Unfollow,** one transaction: delete from `follows` on `attribute_exists(follower_id)` (failed: they don't follow, 200), `ADD followers -1`, `ADD following -1`. The flag stays.

A conflict with another transaction (many follow the same account at once): again, up to 8 times with a random pause, then 503 `busy`.

`following` as asked by feed-service, and whether one person follows another, are read **consistently** from the table. `followers` comes from the index, which may be a moment behind.

## feed-service, key `feedservice`

### `feed-entries`

| | |
|---|---|
| Key | `user_id`, `post_id` |
| Attributes | `author_id`, `expires_at` (30 days after the post was made) |

Put without a condition: the same entry again changes nothing. Read consistently, newest first.

### `readers`

| | |
|---|---|
| Key | `user_id` |
| Attributes | `last_seen`, `complete_from` (the floor: below this post id the stored feed may have holes; not there: never raised), `building` (true, or not there), `revision` (N, not there: 0) |

The floor goes up only: `SET complete_from = :id`, condition `attribute_not_exists(complete_from) OR complete_from < :id`. `ADD revision 1` after entries were put or removed because of a follow or an unfollow (`feeds.md`).

### `fan-outs`

| | |
|---|---|
| Key | `post_id`, `part` (N, from 0) |
| Attributes | `followers` (asked), `copied` (put into a feed), `popular` (true, or not there), `at`, `expires_at` (7 days) |

*(Decided here: a third table, for "copied to 41 feeds".)* Each part of a fan-out puts its own row, so doing it twice doesn't count twice.

## The relay, in post-service and follow-service

Reads the table's stream and sends each record to a queue (`events.md`). **`stream-positions`** holds who reads which shard, and how far (gap 4):

| | |
|---|---|
| Key | `shard` (the shard's id) |
| Attributes | `position` (the last record SQS has taken), `lease_owner` (a random id per start of an instance), `lease_until`, `finished` (true: read to its end) |

| Step | Write | Condition |
|---|---|---|
| take a shard | `SET lease_owner = :me, lease_until = :now + 10 s` | `attribute_not_exists(lease_owner) OR lease_until < :now OR lease_owner = :me` |
| after a batch was sent, and at least every 3 s | the same, and `SET position` if there is a new one | `lease_owner = :me` |
| its end | `SET finished = true` | `lease_owner = :me` |
| stopping | `SET lease_until = 0` | `lease_owner = :me` |

- **A failed condition means the shard is somebody else's now:** forget the iterator and everything read but not sent.
- The position is written only once SQS has taken the whole batch. So after a crash records may be sent twice, never left out. Every reader bears that.
- A shard is read only when its parent is `finished`, or gone from the stream.
- No position: from the oldest record (`TRIM_HORIZON`). Streams keep 24 hours, so an SQS outage longer than that loses posts: one `ERROR` line, and a known limit.
- Killed, an instance keeps its shards for up to 10 s: posts and follows are that much later once. Clocks that differ cost a repeat, never a loss.
- Looks every 100 ms. One log line when the store or the queue goes, one when it is back.
