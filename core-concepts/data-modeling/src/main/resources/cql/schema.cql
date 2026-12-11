-- Episodes 7 and 7b: Cassandra has no Flyway; the app runs this at startup (every statement is IF NOT EXISTS).
-- One keyspace per option, as the Postgres episodes use one schema per option. One node, so one replica.

-- Episode 7, sql_shaped: the listings table as it would look in SQL, keyed by the listing's id.
CREATE KEYSPACE IF NOT EXISTS sql_shaped WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 1};
CREATE TABLE IF NOT EXISTS sql_shaped.listings (
    id         bigint PRIMARY KEY,
    seller_id  bigint,
    category   text,
    title      text,
    created_at timestamp
);

-- Episode 7, table_per_query: one table per query. The partition key is what the query asks for; the clustering
-- key keeps each partition's rows in the order the page wants.
CREATE KEYSPACE IF NOT EXISTS table_per_query WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 1};
CREATE TABLE IF NOT EXISTS table_per_query.listings_by_seller (
    seller_id  bigint,
    created_at timestamp,
    id         bigint,
    category   text,
    title      text,
    PRIMARY KEY ((seller_id), created_at, id)
) WITH CLUSTERING ORDER BY (created_at DESC, id DESC);
CREATE TABLE IF NOT EXISTS table_per_query.listings_by_category (
    category   text,
    created_at timestamp,
    id         bigint,
    seller_id  bigint,
    title      text,
    PRIMARY KEY ((category), created_at, id)
) WITH CLUSTERING ORDER BY (created_at DESC, id DESC);

-- Episode 7b, seller_partition: episode 7's shop table. One partition per seller, however much the seller posts.
CREATE KEYSPACE IF NOT EXISTS seller_partition WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 1};
CREATE TABLE IF NOT EXISTS seller_partition.listings (
    seller_id  bigint,
    created_at timestamp,
    id         bigint,
    title      text,
    PRIMARY KEY ((seller_id), created_at, id)
) WITH CLUSTERING ORDER BY (created_at DESC, id DESC);

-- Episode 7b, seller_month: the month joins the partition key, so a partition holds one seller's month at most.
CREATE KEYSPACE IF NOT EXISTS seller_month WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 1};
CREATE TABLE IF NOT EXISTS seller_month.listings (
    seller_id  bigint,
    month      int,
    created_at timestamp,
    id         bigint,
    title      text,
    PRIMARY KEY ((seller_id, month), created_at, id)
) WITH CLUSTERING ORDER BY (created_at DESC, id DESC);
-- The months each seller has listings in, so a page can step back past empty months straight to the next one that
-- has rows. Adding to a set is idempotent and order-free, so concurrent writes need no read first.
CREATE TABLE IF NOT EXISTS seller_month.seller_months (
    seller_id bigint PRIMARY KEY,
    months    set<int>
);
