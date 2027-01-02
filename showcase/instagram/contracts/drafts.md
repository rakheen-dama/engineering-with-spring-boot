# Drafts

An upload is a **draft**. A post exists only when its media is ready: then one transaction closes the draft and writes the post, whose id is made in that moment. post-service alone changes a draft, always with a condition on the status it has; whoever comes second finds the
condition broken and is told how things stand. Attributes and expressions: `dynamodb.md`. Test vectors: `vectors/drafts.json`, `vectors/draft-ids.json`.

| Setting | Value |
|---|---|
| photos / videos, at most | `MAX_PHOTO_SIZE` 8 MB / `MAX_VIDEO_SIZE` 4 GB, locally 200 MB (1 MB is 1,048,576 bytes) |
| a part | 5 MiB (5,242,880 bytes), the last one what is left |
| a signed address | 1 hour |
| drafts one person may have in `uploading` | 10 (counted from an index: two announcements at the same moment may make 11) |
| finishing waits for storage | 8 s, then it answers 202 all the same |
| the sweep | every 10 s, in every instance |
| abandoned | 24 h without a sign of life |
| an upload takes at most | 30 days |
| runs of one draft | 5, then it is refused, `gave-up` |
| a refused or discarded draft is kept | 30 days (`expires_at`) |
| a posted draft is kept | for good: with its row gone, the same person and key would make the same id again, and write over the old post's original and pictures |

## Statuses

| Status | Means | Who sees it |
|---|---|---|
| `opening` | announced; storage hasn't opened the upload yet | nobody |
| `uploading` | parts are on their way | its owner |
| `finishing` | the owner said "that was all", and storage is putting the file together | its owner |
| `uploaded` | storage has the file; no run has asked yet | its owner |
| `processing` | a run has asked and was told yes | its owner |
| `posted` | closed: there is a post, `postId` | its owner. In the list for 10 minutes more |
| `refused` | closed: `refusal` says why | its owner |
| `discarded` | closed: taken back, or abandoned | nobody: 404, as if it weren't there |

Somebody else's draft is 404 too. **No draft is ever shown to anybody but its owner,** and a draft's id as a post's address is 404 before and after: posts have ids of their own.

## The draft's id

```
draft id = the first 16 bytes of sha256( <person's id> + "\n" + <Idempotency-Key> ), with the version set to 8 and the variant to RFC 9562's, as a UUID in lower case
```

So the same person and key always mean the same draft (gap 1), without a lookup, and another person's same key means another one. `Idempotency-Key` is needed: without one, 400 naming it. The page makes a new random one each time somebody presses *Post*, and keeps it until an answer has come.

## Who may move it

"Otherwise" is the answer when the status is none of those in *From*. Every move also sets `changed_at` and adds one to `version`.

| Move | By | From | To | Said again | Otherwise |
|---|---|---|---|---|---|
| announce | its owner | – | `opening` | the draft as it is now | below |
| opened | announce, once storage has opened the upload | `opening` | `uploading` | – | the new upload is aborted |
| finish | its owner | `uploading` | `finishing` | 202, the draft as it is now | 404 if `discarded` |
| stored | finish, or the sweep, once storage has the file | `finishing` | `uploaded` | – | nothing: a run was quicker |
| start | a run | `finishing`, `uploaded`, `processing` | `processing` | yes, and the same run is counted once | below |
| ready | a run | `processing` | `posted` | 200 with the same `postId` | below |
| refuse | a run | `processing` | `refused` | 200, the reason stays the first one | below |
| give up | the sweep | `finishing`, for over a minute, with no file in storage, and its parts gone or aborted by the sweep just before | `refused`, `gave-up` | – | nothing |
| discard | its owner | `uploading`, `refused` | `discarded` | 204 | 409 `draft-finished` |
| abandon | the sweep; post-service at the next call | `uploading`, without a sign of life for 24 h; or announced over 30 days ago, at its next call | `discarded` | – | nothing |

Nothing leads out of `posted`, `refused` (but to `discarded`) or `discarded`.

## Announcing

`POST /api/drafts {kind, caption, sizeBytes, fingerprint}`:

1. Check everything first: 400 names the field (`sizeBytes`: "at most 8 MB").
2. Count the caller's drafts in `opening` and `uploading`, this one left out. Ten or more, and this one isn't there yet: 409 `too-many-drafts`.
3. Put the draft, `opening`, on the condition that there is none with this id.
4. **It was there.** Another kind, caption, size or fingerprint: 400 naming `Idempotency-Key`. `discarded`: 404. `opening`: wait up to 1 s for the other request; if it is still `opening` then, that request has died, so go on with 5 (the draft may be older than a minute and go any moment: then 503 `busy`). Any other status: **200** with the draft
   as it is, also when it has long been posted.
5. Open the upload in storage, then move to `uploading` with its `upload_id`. **201.** If the move fails because somebody else made it, abort our upload and answer 200.

Storage isn't answering: 503 `storage-unavailable`. The draft stays `opening`, is shown nowhere, and the same key goes on with it; the sweep removes it after a minute.

## Uploading

- `GET …/upload` asks **storage** which parts it has: a report that got lost costs nothing. Going on after a break: choose the file again, compare the fingerprint, send only what is `missing`.
- `POST …/addresses` wants the fingerprint: 409 `different-file`. At most 20 at a time.
- `PUT …/parts/{part}` is checked against storage (409 `part-not-stored`) and only counts for "4 of 8 parts" in the list. Addresses and reports are signs of life.
- After `finish` all three answer 409 `draft-finished`.

## Finishing

`POST …/finish`. In this order:

1. Not `uploading`: 202 with the draft as it is (`posted` too, with its `postId`).
2. Ask storage for the parts. Some missing, or of the wrong size: 409 `parts-missing` with their numbers, and nothing changes. Storage isn't answering: 503, and nothing changes.
3. `uploading` → `finishing`. Only whoever makes this move goes on; anybody else answers as in 1. **The move comes before storage is told,** so storage's event can never find an `uploading` draft.
4. Tell storage to put the file together (8 s at most for 2 to 4), then `finishing` → `uploaded`. If storage takes longer, or the service dies here, the sweep goes on.

202.

## The sweep

Every 10 s, by the index `by-open`. Two instances at once do no harm: each move has its condition.

- `finishing` for over 10 s: storage has the file (`HEAD`) → `uploaded`. It has all parts → told again. Neither, and over a minute → abort the upload, look for the file once more, then *give up*: so no parts stay behind that nobody looks after. **"Forbidden" for a `HEAD` means "not there"**, as real S3 says 403 and not 404 to whoever may not list: go on and ask for the parts. If that is forbidden too, storage counts as away. A draft that fails doesn't end the round for the others.
- `opening` for over a minute: removed.
- `uploading` without a sign of life for 24 h → `discarded`.
- `discarded`, and its parts may still be in storage: aborted there, then out of the index. "No such upload" counts as done (a refused draft has none any more). So a draft can be discarded while storage is away.

## Starting a run

`POST /internal/drafts/{draftId}/start {run}`, the first step of every run. 200 with `start: true`, the owner, kind, size, `uploadedAt`, and which run this is (each new run id counts once). A run that hears more than 5 does no work and reports `refused`, `gave-up`.

| The draft is | Answer | The run |
|---|---|---|
| `finishing`, `uploaded`, `processing` | 200 `start: true` | begins |
| `posted` | 200 `start: false`, `already-posted` | ends, *completed*. It removes nothing |
| `refused` | 200 `start: false`, `already-refused` | ends, *completed*. It removes the uploaded file |
| `discarded`, or nobody knows it | 200 `start: false`, `unknown-draft` | the same: it removes the uploaded file |
| `opening`, `uploading` | 409 `draft-not-uploaded` | ends, ***failed*:** a completed run would block the real one, which has the same id. It can't happen as long as step 3 above comes first |

## Ready

`PUT /internal/drafts/{draftId}/ready {media}` once every file is in place.

1. Make a post id: a UUIDv7 of **now**. A new one for each try, also when the same request tries again.
2. One `TransactWriteItems`: update the draft to `posted` with this `postId`, condition `draft_status = processing`; put the post, condition `attribute_not_exists(post_id)`. Both or neither.
3. It went through: **200** `{postId, created: true}`.
4. The draft's condition failed: read the draft consistently and answer by what it is:

| The draft is | Answer | The run |
|---|---|---|
| `posted` | **200** `{postId, created: false}`: the post's id from the draft | goes on as if it had been the first. This is also how an answer that got lost is heard again |
| `refused`, `discarded` | 409 `draft-closed` | removes `media/<draft id>/` and the uploaded file, ends *completed* |
| `opening`, `uploading`, `finishing`, `uploaded` | 409 `draft-not-uploaded`: no run ever asked | ends *failed* |
| not there | 404 `not-found` | as `draft-closed` |

5. A conflict with another transaction: again, up to 5 times with a random pause, then 503 `busy`. No answer, or a timeout: 503 `database-unavailable`. Nobody knows then whether it went through; the same request again finds out, by 4.

**The post id is the order of the feed,** so a video that took three minutes lands above what was posted meanwhile. Nothing else may make a post: there is no `POST /api/posts`.

The post's record in the table's stream is what starts the fan-out (`events.md`). Nothing has to be sent here, and nothing can be forgotten.

## Refusing

`PUT /internal/drafts/{draftId}/refused {reason, text}`, **before** the run removes anything it published: the answer decides. 200: now it removes `media/<draft id>/`, tried for a day. `posted`: 409 `draft-closed`, and nothing changes: the run ends *completed* and removes nothing any more. Other answers as above.

If `refused` and `ready` are ever on their way at the same time (a worker everybody thought dead), one of them wins and the other is 409.

## When storage's event gets lost

processing-service asks every 30 s for `GET /internal/drafts/waiting`: drafts that are `uploaded` or `processing` and haven't changed for over a minute, the longest first. It starts a run for each, exactly as for an event. One that is under way refuses a second start with the same id, and nothing happens. So a lost event costs about
90 s, and a run that Temporal lost is begun again. A draft stuck in `finishing` first becomes `uploaded` by the sweep.

| What is lost | Who finds it | After |
|---|---|---|
| the answer to an announcement | the same key again | at once |
| a report of a part | `GET …/upload`, and finish: both ask storage | at once |
| the answer to *finish* | *finish* again | at once |
| post-service, between steps 3 and 4 of finishing | storage's event if the file was there already, else the sweep | 20 s |
| storage's event | the question above | 90 s at most |
| the answer to *ready* | *ready* again, by Temporal | its next try |
| processing-service, in the middle | Temporal: what was running is done again | 10 s, or its start |
| the whole run | the question above | 90 s at most |
