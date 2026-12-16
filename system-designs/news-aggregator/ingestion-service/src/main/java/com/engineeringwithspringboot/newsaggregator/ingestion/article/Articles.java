package com.engineeringwithspringboot.newsaggregator.ingestion.article;

import com.engineeringwithspringboot.newsaggregator.ingestion.publish.ArticleTopics;
import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publisher;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.FeedItem;
import com.engineeringwithspringboot.newsaggregator.ingestion.trace.TraceContexts;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code articles} table. Every new article, and every change to one, is a new version written with its
 * outbox row in one transaction.
 */
@Component
public class Articles {

    /** What the tests and operators read back: one article as this service holds it. */
    public record Stored(UUID id, String publisherId, String sourceKey, String url, String title, String category,
                         Instant publishedAt, String imageUrl, int version, Instant discoveredAt,
                         String discoveredVia) {
    }

    /** The result of one sighting. */
    public enum Outcome { NEW, CHANGED, UNCHANGED, SKIPPED }

    private final JdbcClient jdbc;
    private final Identity identity;
    private final ArticleTopics topics;
    private final TraceContexts traces;
    private final JsonMapper json;

    Articles(JdbcClient jdbc, Identity identity, ArticleTopics topics, TraceContexts traces, JsonMapper json) {
        this.jdbc = jdbc;
        this.identity = identity;
        this.topics = topics;
        this.traces = traces;
        this.json = json;
    }

    /** The id an article already has under this sighting's identity, if it is known. */
    public Optional<UUID> known(Publisher publisher, FeedItem item) {
        return jdbc.sql("SELECT id FROM articles WHERE publisher_id = :p AND source_key = :k")
                .param("p", publisher.id()).param("k", identity.key(item)).query(UUID.class).optional();
    }

    private record Existing(UUID id, String url, String title, String summary, String category, String imageUrl,
                            int version, Instant publishedAt, Instant discoveredAt, String thumbnails) {

        boolean differsFrom(String newUrl, String newTitle, FeedItem item) {
            return !Objects.equals(url, newUrl) || !Objects.equals(title, newTitle)
                    || !Objects.equals(summary, item.summary()) || !Objects.equals(category, item.category())
                    || !Objects.equals(imageUrl, item.imageUrl());
        }
    }

    /**
     * Stores one sighting: a new article (version 1), a change to a known one (the next version), or nothing.
     * {@code thumbnails} are only passed by episode 7's inline ❌ option.
     */
    @Transactional
    public Outcome accept(Publisher publisher, FeedItem item, String via, Instant now, UUID newId,
                          Map<String, String> thumbnails) {
        var key = identity.key(item);
        var url = identity.url(item);
        var title = item.title() == null ? url : item.title();
        var existing = jdbc.sql("""
                SELECT id, url, title, summary, category, image_url, version, published_at, discovered_at,
                       thumbnails::text AS thumbnails
                FROM articles WHERE publisher_id = :p AND source_key = :k FOR UPDATE""")
                .param("p", publisher.id()).param("k", key)
                .query(Existing.class).optional();
        if (existing.isEmpty()) {
            int inserted = jdbc.sql("""
                    INSERT INTO articles (id, publisher_id, source_key, url, title, summary, category, published_at,
                                          image_url, thumbnails, version, discovered_at, discovered_via, updated_at)
                    VALUES (:id, :p, :k, :url, :title, :summary, :category, :published, :image, :thumbs::jsonb, 1,
                            :now, :via, :now)
                    ON CONFLICT (publisher_id, source_key) DO NOTHING""")
                    .param("id", newId).param("p", publisher.id()).param("k", key).param("url", url)
                    .param("title", title).param("summary", item.summary()).param("category", item.category())
                    .param("published", Timestamp.from(item.publishedAt())).param("image", item.imageUrl())
                    .param("thumbs", thumbnails == null ? null : json.writeValueAsString(thumbnails))
                    .param("now", Timestamp.from(now)).param("via", via)
                    .update();
            if (inserted == 0) {
                // A push and a poll found it at the same moment, and the other one committed first: it is known now.
                return accept(publisher, item, via, now, newId, thumbnails);
            }
            publish(new ArticleEvent(newId, 1, publisher.id(), publisher.region(), item.category(), url, title,
                    item.summary(), item.publishedAt(), item.imageUrl(), thumbnails, now));
            return Outcome.NEW;
        }
        var known = existing.get();
        if (!identity.acceptsCorrections()) {
            return Outcome.SKIPPED;
        }
        if (!known.differsFrom(url, title, item)) {
            return Outcome.UNCHANGED;
        }
        int version = known.version() + 1;
        jdbc.sql("""
                UPDATE articles SET url = :url, title = :title, summary = :summary, category = :category,
                       -- thumbnails made inline for the old image don't describe the new one
                       thumbnails = CASE WHEN image_url IS DISTINCT FROM :image THEN NULL ELSE thumbnails END,
                       image_url = :image, version = :version, updated_at = :now
                WHERE id = :id""")
                .param("url", url).param("title", title).param("summary", item.summary())
                .param("category", item.category()).param("image", item.imageUrl()).param("version", version)
                .param("now", Timestamp.from(now)).param("id", known.id())
                .update();
        // Thumbnails made inline stay valid while the image is the same one.
        Map<String, String> keptThumbnails = known.thumbnails() == null
                || !Objects.equals(known.imageUrl(), item.imageUrl()) ? null
                : json.readValue(known.thumbnails(), new TypeReference<Map<String, String>>() { });
        publish(new ArticleEvent(known.id(), version, publisher.id(), publisher.region(), item.category(), url,
                title, item.summary(), known.publishedAt(), item.imageUrl(), keptThumbnails, known.discoveredAt()));
        return Outcome.CHANGED;
    }

    /** How many of a publisher's articles were published after {@code since} (episode 4's tiers). */
    public int publishedSince(String publisherId, Instant since) {
        return jdbc.sql("SELECT count(*) FROM articles WHERE publisher_id = :p AND published_at > :since")
                .param("p", publisherId).param("since", Timestamp.from(since)).query(Integer.class).single();
    }

    public List<Stored> byPublisher(String publisherId) {
        return jdbc.sql("""
                SELECT id, publisher_id, source_key, url, title, category, published_at, image_url, version,
                       discovered_at, discovered_via
                FROM articles WHERE publisher_id = :p ORDER BY published_at DESC, id DESC""")
                .param("p", publisherId).query(Stored.class).list();
    }

    private void publish(ArticleEvent event) {
        jdbc.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:topic, :key, :payload, :trace)")
                .param("topic", topics.articles()).param("key", event.id().toString())
                .param("payload", json.writeValueAsString(event)).param("trace", traces.current())
                .update();
    }
}
