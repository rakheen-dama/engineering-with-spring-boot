# Feeds

How a post gets into feeds, what a follow and an unfollow do to them, and what a page answers. feed-service's rules; the rows are in `dynamodb.md`. Test vectors: `vectors/pages.json`, `vectors/newest.json`.

| Setting | Value |
|---|---|
| posts put into a feed that is built or filled up | 200 |
| followers in one chunk | 500 |
| a feed is kept up to date for | 30 days after the last visit. A page builds it anew from **29** days on |
| a feed entry lives | 30 days from when the post was made |
| popular | from `POPULAR_FROM` followers: 50 locally, 10,000 in production |
| which popular accounts a reader follows is kept | 5 s, and only for the same `revision` |
| the newest 50 posts of a popular account are kept | 3 s |
| follow-service's list of popular accounts is kept | 5 s |
| the second look after an unfollow | 120 s later |
| feeds built at once, by one post-service | 4; one more waits 500 ms, then 503 `busy` |

Nobody's own posts are in their own feed. *(Decided here.)*

## A new post

A `post-created` message:

1. Ask follow-service about the author (consistent). **Popular:** nobody gets a copy; row 0 in `fan-outs` with `popular`, done. Nobody knows the author: done.
2. Read the first 500 followers. No more than that: copy to them, row 0. More: deal them out, a `fanout-chunk` message for every 500, numbered from 0.
3. **Copying** (here, or for a chunk): of these people, those who were here in the last 30 days (`readers`, consistent); an entry for each; the `fan-outs` row of this part.

Any of it may be done twice.

## Following and unfollowing

A `follow-changed` message says `followed` or `unfollowed`. It is only a hint that something happened between two people: **what counts is how things stand now.** *Standing* is `GET /internal/people/{reader}/following/{author}`, a consistent read.

**Filling up** (they follow):
1. The reader isn't active: nothing. Their feed is built when they come.
2. The author is popular: no entries; their posts are fetched on reading.
3. The author's newest 200. If there are 200, raise the floor to the oldest of them **before** anything is stored. Store them.

**Clearing out** (they don't): remove every entry of this author from this reader's feed, popular or not: a query over the reader's entries, all pages, filtered by `author_id`. The floor stays: for the people the reader still follows nothing is missing.

**The handler:**

1. Ask for the standing. `followed`, and they don't follow: nothing. `unfollowed`, and they follow: nothing. The other message sees to it, in whatever order they came. **Only the first time it is received.** A message that comes again (`ApproximateReceiveCount` over 1) may be from a worker that died between 2 and 3, after its deletes had undone the other message's backfill: then it makes the feed fit how things stand now, whatever the message says.
2. Fill up, or clear out.
3. **Ask again.** Changed meanwhile: do the other one, and ask again, until two answers in a row are the same. After three rounds hide the message and begin anew in 2 s.
4. `ADD revision 1` for the reader, also for a popular author: **after** the work, so that whoever sees the new number finds the new entries. Only if the reader has a row (`attribute_exists(user_id)`): one who was never here has no feed yet.
5. After an `unfollowed` that wasn't the second look: send `{type: unfollowed, …, secondLook: true}` with a delay of 120 s.

**The second look** does the same with one difference: if it found nothing to remove, the revision stays, unless the message has been received before: then the try before may have removed something and died before saying so. It sends no third.

### Who can overtake whom

| Race | What happens |
|---|---|
| unfollow, while a **backfill** of the follow before it is under way | the backfill asks again after storing (3), sees it, clears out. If the unfollow comes after that question, its own message is handled after everything was stored |
| unfollow, while a **fan-out** has read the followers and hasn't written yet | the entry may come after the clearing out. The second look removes it. Until then, for two minutes at most, one post of theirs can be in the stored feed |
| unfollow, while the reader's feed is being **built** | the same: the second look |
| follow again, while the unfollow is being **cleared out** | the clearing out asks again (3), sees it, fills up again. Without that, the backfill could be first and the deletes come after it: a hole that nobody would mend |
| follow again within the two minutes | the second look sees that they follow, and does nothing |
| `unfollowed` is heard before the `followed` from earlier | both look at how things stand: nothing is put in |
| a post between unfollowing and following again | the backfill brings it |
| the same message twice | the same again |

**Known limit** (PLAN.md): a fan-out that is repeated more than two minutes after the unfollow, because something was away, can leave that post there. A chunk carries the followers as they were when it was dealt out.

**The page hides the author at once,** by itself: from the moment *Unfollow* is answered, it leaves out this author's posts from what it has and from every page it gets, until it is loaded again or they are followed again. So nobody sees the seconds until the clearing out.

## A page

`GET /api/feed?limit=20&cursor=<the last post's id>`. In this order:

1. Read the reader's row (consistent): `last_seen`, `building`, and the **`revision` the answer will carry.** Before the entries: if something changes in between, the page has an old number and will look again. The other way round it would believe it is up to date.
2. Never here, not for 29 days, or `building` is still set: **build** (below), then go on. A day before the fan-out stops: if both used the same limit, a page could find a reader just active while a fan-out finds them just not, and the post would be missing for good.
3. Read `limit` entries older than the cursor (consistent).
4. Read the floor (consistent). **After** the entries: a backfill raises it before it stores.
5. Ask follow-service which popular accounts they follow (kept 5 s, by reader and revision), and post-service for the posts of each.
6. Merge, newest first, the same post once, `limit` of them.
7. **5 failed:** the answer is what 6 gave, `source` `stored`, `partial`. 8 isn't tried, it needs follow-service too. Otherwise, full and the last one at or above the floor: that is the answer, `source` **`stored`**.
8. Otherwise the stored feed has ended and the feed may go on: everybody they follow (consistent), and the newest posts of all of them together, from post-service: `source` **`built`**. That fails: what 6 gave, `stored` and `partial`.
9. The posts themselves, from post-service. One that isn't there is left out. That doesn't end the feed: whether there is more, and the next cursor, come from the entries of 6 and 8, a left-out one included.

The floor is never below "30 days ago": older entries have expired. `last_seen` is written at most once a day.

**Build:** `last_seen` = now and `building`, **first**, so that from here on every new post is copied; then 8 with 200 posts; 200 of them: raise the floor; store them; take `building` away. If it fails, the page is what is stored, `partial`, and the next visit builds again. Twice at once does no harm.

**How long it waits:** follow-service 200 ms to connect and 300 ms to answer; popular accounts' posts the same; the posts themselves 1 s; building 3 s.

## What a page answers

| | `items` | `partial` | `nextCursor` | The page says |
|---|---|---|---|---|
| all is well, there is more | `limit` | false | the last post's id | – |
| the end | fewer | false | null | "You've seen it all" |
| nobody followed, or nothing posted | none | false | null | whom to follow |
| follow-service is away, or the popular accounts' posts | what is stored | **true** | the last post's id | "Some posts are missing right now" |
| the same, and nothing is stored from here on | none | **true** | null | the same, with *Try again*. Never "you've seen it all" |
| post-service is away | – | – | – | 503 `posts-unavailable`. The page keeps what it has |
| DynamoDB is away | – | – | – | 503 `database-unavailable`. The same |

**`partial` means "we can't tell", not "we know of a gap":** without follow-service nobody knows whether the reader follows a popular account. `missing` says what: `popular-accounts` (5 failed) or `older-posts` (8 or a build failed).

**Null is the end only when `partial` is false.**

**A later page that was partial** (added from the UI's report): the page marks the gap where it is and offers *Try again*. Once its first page comes back whole, it loads anew by itself at the top; scrolled down it says "Your feed has changed". So no gap is left without a word.

## Finding out that there is something new

Every 3 s, while the tab is visible, the page asks `GET /api/feed/newest`: the first 20 of 1, 3, 5 and 6, as ids and authors, with `revision` and `partial`. It builds nothing, asks for no post's text, and marks no visit. The first of these that applies:

1. **The page's first page was `partial`:** it asks for the first page itself instead of `newest`, every 3 s, until one comes that isn't. Then as in 2.
2. **`revision` is higher than that of its first page:** a follow or an unfollow has changed the feed somewhere. At the top, or with no posts yet: the page loads the first page again by itself. Scrolled down: "Your feed has changed", and pressing it does the same.
3. **New posts:** those in `newest` that the page doesn't have, of authors it doesn't hide, and that are newer than the oldest post it has (or any, if it has seen the end). "3 new posts"; all 20: "20+ new posts". Pressing it loads the first page again and goes to the top. Nothing moves by itself. Comparing with *every* post it has, not only
   with the newest, finds the one that came late because something was away.

`newest` that fails takes nothing off the page. Three failures in a row (about 10 s), and the page says "Your feed isn't answering" where the reader can see it, until an answer comes; one or two are a hiccup and say nothing. One answer at a time: an answer to a question asked before the last reload is thrown away.

## How many feeds

`GET /api/posts/{postId}/copies`: the sum over the post's `fan-outs` rows: `{copies, parts, popular}`. Empty until the worker got to it, so `parts` 0 means "not yet".
