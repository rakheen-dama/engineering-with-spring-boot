-- Episodes 6-7: ids for posts that live on the shards. The main database only hands out the
-- sequence part; the shard databases (db/shard) hold the posts.
CREATE SEQUENCE sharded_post_ids;
