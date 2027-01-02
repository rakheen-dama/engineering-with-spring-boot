# Redis

Posts that are read a lot, in **three copies**: three servers that know nothing of each other, all post-service's. Each read asks one of them, chosen at random, so a viral post is soon on all three and its reads are spread over them. Nothing on disk, 32 MB each, `allkeys-lru`. User `post` may touch `post:*` and use no `@admin` or `@dangerous` command.

| Key | Value | Expires |
|---|---|---|
| `post:<post id>` | the post as `GET /api/posts/{postId}` answers it, without `facts`: JSON | 60 s |

**Reading** up to 100 posts: one `MGET` on the chosen server; what it doesn't have comes from DynamoDB (`BatchGetItem`, again for `UnprocessedKeys`), and is put there with `SET … PX 60000`. A post that doesn't exist isn't noted: its id could come into being a moment later.

Posts never change, so a copy is never wrong, and nothing has to be evicted. The minute only bounds how long an old form of the JSON lives after an upgrade: a value that can't be read is a miss.

**A server that doesn't answer is a miss, not an error.** 200 ms for a command; then it is left alone for 1 s, and its readers go to DynamoDB. **Connecting takes place beside the readers**, never in a reader's time: 2 s at most, begun when the service starts and again after a failure; until it is there, that server is a miss. They don't try a second server: a viral post's readers would all arrive there at once. post-service starts without any of them (gap 6), and they aren't part of its readiness.
One log line when a server goes, one when it is back.

Who answered is in `cache` on the internal batch and in the facts: `{node, hits, loaded}`, nodes counted from 1 in the order of `REDIS_NODES`; `node` null: no server was asked or answered.
