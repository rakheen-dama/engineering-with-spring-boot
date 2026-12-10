package com.engineeringwithspringboot.datamodeling.sharding;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Episode 6: writes listings to the shard a {@link ShardKey} picks, and reads them back by asking shards. */
@Component
public class ShardedListings {

    public record Listing(long id, long sellerId, String title, Instant createdAt) {
    }

    /** The listings found, and how many shards were asked to find them. */
    public record Answer(List<Listing> listings, int shardsAsked) {
    }

    private final Shards shards;

    public ShardedListings(Shards shards) {
        this.shards = shards;
    }

    public void add(ShardKey key, List<Listing> listings) {
        var byShard = listings.stream().collect(Collectors.groupingBy(l -> key.shardOf(l.sellerId(), l.createdAt())));
        byShard.forEach((shard, rows) -> shards.jdbc(shard).batchUpdate(
                "INSERT INTO listings (id, seller_id, title, created_at) VALUES (?, ?, ?, ?)", rows, 1_000,
                (ps, l) -> {
                    ps.setLong(1, l.id());
                    ps.setLong(2, l.sellerId());
                    ps.setString(3, l.title());
                    ps.setTimestamp(4, Timestamp.from(l.createdAt()));
                }));
    }

    /** A seller's shop: all their listings, newest first. */
    public Answer shop(ShardKey key, long sellerId) {
        var asked = new TreeSet<>(key.shardsOf(sellerId));
        var found = new ArrayList<Listing>();
        for (int shard : asked) {
            found.addAll(shards.jdbc(shard).query(
                    "SELECT id, seller_id, title, created_at FROM listings WHERE seller_id = ? ORDER BY created_at DESC",
                    (rs, n) -> new Listing(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getTimestamp(4).toInstant()),
                    sellerId));
        }
        found.sort(Comparator.comparing(Listing::createdAt).reversed());
        return new Answer(found, asked.size());
    }

    /** The newest listings from any seller: every shard is asked for its newest, then they are merged. */
    public Answer newestAnywhere(int limit) {
        var found = new ArrayList<Listing>();
        for (int shard = 0; shard < Shards.COUNT; shard++) {
            found.addAll(shards.jdbc(shard).query(
                    "SELECT id, seller_id, title, created_at FROM listings ORDER BY created_at DESC LIMIT ?",
                    (rs, n) -> new Listing(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getTimestamp(4).toInstant()),
                    limit));
        }
        found.sort(Comparator.comparing(Listing::createdAt).reversed());
        return new Answer(found.subList(0, Math.min(limit, found.size())), Shards.COUNT);
    }

    /** Listings created at or after {@code since}, per shard. */
    public long[] createdSince(Instant since) {
        var counts = new long[Shards.COUNT];
        for (int shard = 0; shard < Shards.COUNT; shard++) {
            counts[shard] = shards.jdbc(shard).queryForObject("SELECT count(*) FROM listings WHERE created_at >= ?",
                    Long.class, Timestamp.from(since));
        }
        return counts;
    }

    public void clear() {
        for (int shard = 0; shard < Shards.COUNT; shard++) shards.jdbc(shard).execute("TRUNCATE listings");
    }
}
