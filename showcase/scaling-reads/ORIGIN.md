# Origin

**Source:** [`engineering-patterns/scaling-reads`](../../engineering-patterns/scaling-reads/README.md), read at commit
`145e476` (the lesson module last changed in `e6eeb05`, 2026-12-15). Planned and approved on 2026-12-18
([PLAN.md](PLAN.md), with the decisions at its end).

The code started from the lesson's kept strategies and was reshaped. It does not depend on lesson code. The lesson has
no measurements (its results table is empty): the choices rest on its contracts, which count.

## The scenario these choices assume

Thousands of reads for one write; a few thousand products; very uneven interest, where one product can draw half of all
reads; readers who expect a review they just sent to be there. One Postgres, one Redis, several app instances.

## Choices kept

| Concern | Kept | From the lesson | Switch to … if |
|---|---|---|---|
| Reading one product | one statement, an index for each thing it looks up | ep 1–2, `ProductReadContractTest` | – |
| Rating and number of reviews | a summary row per product, changed in the review's transaction | ep 4, `DenormalizedLiveStrategyTest` | hundreds of reviews a second on one product: collect them first ([scaling-writes](../../engineering-patterns/scaling-writes/README.md)) |
| Pages read again and again | Redis in front; a change makes the cached page unusable at once, by version | ep 6, `VersionedCacheStrategyTest` | a product changes nearly as often as it is read: let the writer put the new page in |
| Many readers miss at once | one rebuild at a time, the others wait, also across instances | ep 7, `StampedeContractTest`, `CoalescedCacheStrategyTest` (the late reader) | a few instances and cheap rebuilds: drop the turn in Redis |
| Everybody reads one key | 8 copies of every page, one picked at random | ep 8, `FanoutCacheStrategyTest` | a far larger catalogue: copies only for what is hot now, or a short-lived copy inside each instance |
| Expiry | 5 minutes, ±10% | the lesson's value; the spread is new | – it is the safety net, not how changes show |
| Lists | the summary table by index, 24 rows, not cached | the lesson's table, which its cached reads don't use | lists become the hot page: cache the first one the same way |

## The lesson's classes, and where they went

| Lesson | Here |
|---|---|
| `IndexedReadStrategy` (one join) | `pages/PageQuery`: the same idea, from the summary, with the newest 5 reviews |
| `DenormalizedLiveStrategy`, `ProductSummary` | `product_summaries`, changed in `changes/Changes` and `reviews/Reviews` |
| `VersionedCacheStrategy` | `pages/Copies` (versions in the value, marks) and `pages/ProductPages` |
| `CoalescedCacheStrategy` | `pages/Rebuilds` (in the instance) and the product's turn in Redis (`Copies.takeTurn`) |
| `FanoutCacheStrategy` | `Copies.COUNT` copies of every page |
| `ProductWriter`, `onProductUpdated` | `changes/Changes`: one transaction, then the mark; `changes/Refreshes` and `changes/Sweeper` finish what was interrupted |
| `ProductController` | `web/ProductsController`, `web/ReviewsController` |

## Dropped

- Every ❌ option (`denormalized-stale`, `stale-cache`, `stampede-naive`, `hotkey-naive`) and the early steps that later
  ones replace (`naive`, the all-reviews join).
- `ProductReadStrategy` and `?strategy=`, `ReadMetrics`, and the `CacheMissGate` hook in main code: the tests replace an
  ordinary collaborator (`HeldCopies`) instead.
- JPA (every statement here is written out) and `spring-boot-docker-compose`.

## Added beyond the lesson

What the episodes need once they are combined; each has a test with its number in `CombinedProblemsTest` (the numbers are
those of PLAN.md section 2).

- **The version is in the value, not in the key's name** (1). Asking for the current version would be one more key that
  everybody reads.
- **One rebuild fills all 8 copies** (2).
- **A change leaves a mark behind** (3). Deleting the key, as the lesson does, can't stop a rebuild that has already read
  the old page from storing it afterwards.
- **Nobody joins a rebuild that has already read** (4), so a shopper who reloads after a review sees it.
- **A change is answered when all 8 copies are marked** (5).
- **A note in the change's transaction** (7) for what happens between the commit and the mark.
- **A Redis that comes back isn't believed until every open note is applied** (8), and a page built before it was lost
  isn't stored in it (9).
- **A page that took too long to rebuild isn't stored, by Redis's clock,** and **a connection that failed once is never used
  again** (`RedisTroubleTest`). Both were found by QA: an instance that had stood still brought an old page back, and after a
  long freeze of Redis the client handed out answers to other people's questions.
- Reading from Redis opens no transaction (10), so cached pages outlive the database.
- The UI, the demo visitors, the books (`/api/products/{id}/check`) and the showcase's production defaults.
