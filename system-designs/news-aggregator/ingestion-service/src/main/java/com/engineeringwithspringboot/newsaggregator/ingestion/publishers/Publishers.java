package com.engineeringwithspringboot.newsaggregator.ingestion.publishers;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The {@code publishers} table. */
@Component
public class Publishers {

    private static final String COLUMNS = """
            id, name, region, feed_url, next_poll_at, tier, etag, last_modified, last_polled_at, hub_url, topic_url,
            push_state, push_secret, subscribe_requested_at, lease_expires_at""";

    private final JdbcClient jdbc;

    Publishers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Registers a publisher (or updates its details); a new one is due at once. A changed feed URL forgets the old
     * feed's validators (its ETag means nothing to the new one) and is polled at once.
     */
    public Publisher register(String id, String name, String region, String feedUrl, Instant now) {
        return jdbc.sql("""
                INSERT INTO publishers (id, name, region, feed_url, next_poll_at)
                VALUES (:id, :name, :region, :feed, :now)
                ON CONFLICT (id) DO UPDATE
                    SET name = excluded.name, region = excluded.region, feed_url = excluded.feed_url,
                        etag = CASE WHEN publishers.feed_url = excluded.feed_url THEN publishers.etag END,
                        last_modified = CASE WHEN publishers.feed_url = excluded.feed_url
                                             THEN publishers.last_modified END,
                        next_poll_at = CASE WHEN publishers.feed_url = excluded.feed_url
                                            THEN publishers.next_poll_at ELSE excluded.next_poll_at END
                RETURNING""" + " " + COLUMNS)
                .param("id", id).param("name", name).param("region", region).param("feed", feedUrl)
                .param("now", ts(now))
                .query(Publisher.class).single();
    }

    public Optional<Publisher> find(String id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM publishers WHERE id = :id").param("id", id)
                .query(Publisher.class).optional();
    }

    public List<Publisher> all() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM publishers ORDER BY id").query(Publisher.class).list();
    }

    /**
     * Claims up to {@code limit} publishers that are due: their {@code next_poll_at} moves to {@code leaseUntil},
     * so another instance (or the next tick) skips them while this one polls. Oldest due first, then by id.
     */
    @Transactional
    public List<Publisher> claimDue(Instant now, Instant leaseUntil, int limit) {
        return jdbc.sql("""
                UPDATE publishers SET next_poll_at = :lease
                WHERE id IN (SELECT id FROM publishers WHERE next_poll_at <= :now
                             ORDER BY next_poll_at, id LIMIT :limit FOR UPDATE SKIP LOCKED)
                RETURNING""" + " " + COLUMNS)
                .param("lease", ts(leaseUntil)).param("now", ts(now)).param("limit", limit)
                .query(Publisher.class).list()
                .stream().sorted((a, b) -> a.id().compareTo(b.id())).toList();
    }

    /**
     * After a poll of {@code feedUrl}: when it is due next, and what to send back next time (conditional GET). A
     * result for a feed URL the publisher no longer has (re-registered during the poll) changes nothing.
     */
    public void polled(String id, String feedUrl, Instant at, Instant next, String tier, String etag,
                       String lastModified) {
        jdbc.sql("""
                UPDATE publishers SET last_polled_at = :at, next_poll_at = :next, tier = :tier, etag = :etag,
                       last_modified = :lastModified WHERE id = :id AND feed_url = :feed""")
                .param("id", id).param("feed", feedUrl).param("at", ts(at)).param("next", ts(next))
                .param("tier", tier).param("etag", etag).param("lastModified", lastModified)
                .update();
    }

    /** A subscription request is on its way to the hub: until it is verified, a verification may come. */
    public void subscribing(String id, String hubUrl, String topicUrl, String secret, Instant now) {
        jdbc.sql("""
                UPDATE publishers SET hub_url = :hub, topic_url = :topic, push_secret = :secret,
                       subscribe_requested_at = :now,
                       push_state = CASE WHEN push_state = 'ACTIVE' THEN 'ACTIVE' ELSE 'PENDING' END
                WHERE id = :id""")
                .param("id", id).param("hub", hubUrl).param("topic", topicUrl).param("secret", secret)
                .param("now", ts(now)).update();
    }

    /** The hub verified our request: active until the lease ends; the next verification needs a new request. */
    public void subscribed(String id, Instant leaseExpiresAt) {
        jdbc.sql("""
                UPDATE publishers SET push_state = 'ACTIVE', lease_expires_at = :until, subscribe_requested_at = NULL
                WHERE id = :id""")
                .param("id", id).param("until", ts(leaseExpiresAt)).update();
    }

    private static java.sql.Timestamp ts(Instant instant) {
        return java.sql.Timestamp.from(instant);
    }
}
