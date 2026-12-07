package com.engineeringwithspringboot.scalingwrites.sharding;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Posts that live on the shards.
 *
 * <ul>
 *   <li>Episode 6 methods take a {@link PlacementStrategy}: where to put a post, which shards to ask.</li>
 *   <li>Episode 7 methods route through the {@link Topology} (slot to shard), so they keep working
 *       while slots move between shards.</li>
 * </ul>
 */
@Component
public class ShardedPosts {

    private static final String COLUMNS = "id, slot, user_id, country, content, like_count";

    public record NewPost(User author, String content) {
    }

    private final Shards shards;
    private final Topology topology;
    private final JdbcClient main;

    public ShardedPosts(Shards shards, Topology topology, JdbcClient main) {
        this.shards = shards;
        this.topology = topology;
        this.main = main;
    }

    // ── Episode 6: placement ────────────────────────────────────────────

    /** Writes the posts where the placement says, one batch per shard. Returns their ids, in order. */
    public List<Long> createAll(PlacementStrategy placement, int shardCount, List<NewPost> posts) {
        var sequences = main.sql("SELECT nextval('sharded_post_ids') FROM generate_series(1, ?)")
                .param(posts.size()).query(Long.class).list();
        var ids = new ArrayList<Long>();
        var perShard = new HashMap<Integer, List<Object[]>>();
        for (int i = 0; i < posts.size(); i++) {
            var post = posts.get(i);
            int slot = Slots.ofUser(post.author().id());
            long id = Slots.postId(sequences.get(i), slot);
            ids.add(id);
            perShard.computeIfAbsent(placement.shardFor(id, post.author(), shardCount), _ -> new ArrayList<>())
                    .add(new Object[] {id, slot, post.author().id(), post.author().country(), post.content()});
        }
        perShard.forEach((shard, rows) -> new JdbcTemplate(shards.dataSource(shard)).batchUpdate(
                "INSERT INTO posts (id, slot, user_id, country, content) VALUES (?, ?, ?, ?, ?)", rows));
        return ids;
    }

    /** "Show me this user's posts": asks every shard the placement says may hold them. */
    public List<ShardedPost> postsByUser(PlacementStrategy placement, int shardCount, User user) {
        var found = new ArrayList<ShardedPost>();
        for (int shard : placement.shardsHolding(user, shardCount)) {
            found.addAll(shards.jdbc(shard).sql("SELECT " + COLUMNS + " FROM posts WHERE user_id = ?")
                    .param(user.id()).query(ShardedPosts::map).list());
        }
        return found;
    }

    // ── Episode 7: routed through the slot map ──────────────────────────

    public long create(User author, String content) {
        int slot = Slots.ofUser(author.id());
        long id = Slots.postId(main.sql("SELECT nextval('sharded_post_ids')").query(Long.class).single(), slot);
        var post = new ShardedPost(id, slot, author.id(), author.country(), content, 0);
        topology.route(slot, route -> {
            insert(route.owner(), post);
            if (route.movingTo() != null) upsertKeepingHigherCount(route.movingTo(), post);   // dual write
            return null;
        });
        return id;
    }

    /** Adds a like. False if the post is not where the topology says it is. */
    public boolean like(long postId) {
        return topology.route(Slots.ofPostId(postId), route -> {
            var updated = shards.jdbc(route.owner())
                    .sql("UPDATE posts SET like_count = like_count + 1 WHERE id = ? RETURNING " + COLUMNS)
                    .param(postId).query(ShardedPosts::map).optional();
            if (updated.isEmpty()) return false;
            // Dual write: the old shard is the source of truth while the slot moves. Copy its
            // new count across, never letting the copy go backwards (counts only grow).
            if (route.movingTo() != null) upsertKeepingHigherCount(route.movingTo(), updated.get());
            return true;
        });
    }

    public Optional<ShardedPost> find(long postId) {
        return topology.route(Slots.ofPostId(postId), route -> shards.jdbc(route.owner())
                .sql("SELECT " + COLUMNS + " FROM posts WHERE id = ?")
                .param(postId).query(ShardedPosts::map).optional());
    }

    /** Insert, or raise the count to the higher of the two. Safe to repeat, safe in any order. */
    public void upsertKeepingHigherCount(int shard, ShardedPost post) {
        shards.jdbc(shard).sql("""
                        INSERT INTO posts (id, slot, user_id, country, content, like_count)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (id) DO UPDATE SET like_count = GREATEST(posts.like_count, excluded.like_count)
                        """)
                .params(post.id(), post.slot(), post.userId(), post.country(), post.content(), post.likeCount())
                .update();
    }

    // ── Shared helpers ──────────────────────────────────────────────────

    public List<ShardedPost> inSlots(int shard, List<Integer> slots) {
        return shards.jdbc(shard).sql("SELECT " + COLUMNS + " FROM posts WHERE slot = ANY(?)")
                .param(slots.toArray(Integer[]::new)).query(ShardedPosts::map).list();
    }

    public void deleteSlots(int shard, List<Integer> slots) {
        shards.jdbc(shard).sql("DELETE FROM posts WHERE slot = ANY(?)").param(slots.toArray(Integer[]::new)).update();
    }

    public void insert(int shard, ShardedPost post) {
        shards.jdbc(shard).sql("INSERT INTO posts (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?)")
                .params(post.id(), post.slot(), post.userId(), post.country(), post.content(), post.likeCount())
                .update();
    }

    /** Row count on each shard database (all of them, including ones not in use yet). */
    public Map<Integer, Long> rowsPerShard() {
        var rows = new HashMap<Integer, Long>();
        for (int shard = 0; shard < shards.max(); shard++) {
            rows.put(shard, shards.jdbc(shard).sql("SELECT count(*) FROM posts").query(Long.class).single());
        }
        return rows;
    }

    /** Demo/test reset: empties every shard. */
    public void deleteAll() {
        for (int shard = 0; shard < shards.max(); shard++) shards.jdbc(shard).sql("TRUNCATE posts").update();
    }

    private static ShardedPost map(ResultSet rs, int row) throws SQLException {
        return new ShardedPost(rs.getLong("id"), rs.getInt("slot"), rs.getLong("user_id"),
                rs.getString("country"), rs.getString("content"), rs.getLong("like_count"));
    }
}
