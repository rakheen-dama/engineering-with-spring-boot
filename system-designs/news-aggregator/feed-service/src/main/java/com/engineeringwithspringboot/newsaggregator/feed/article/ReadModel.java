package com.engineeringwithspringboot.newsaggregator.feed.article;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * This service's copy of the articles. Applying an event is idempotent: an article version it already has (a
 * redelivery, a replay of the topic) changes nothing.
 */
@Component
public class ReadModel {

    static final String COLUMNS = """
            id, publisher_id, region, category, title, summary, url, published_at, thumbnails::text AS thumbnails,
            version, rev""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ReadModel(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Stores a newer version of an article and returns it; empty if this one is not newer than what is stored. */
    public Optional<ArticleView> apply(ArticleEvent e) {
        return jdbc.sql("""
                INSERT INTO articles (id, publisher_id, region, category, title, summary, url, published_at,
                                      image_url, thumbnails, version, rev)
                VALUES (:id, :publisher, :region, :category, :title, :summary, :url, :published, :image,
                        :thumbs::jsonb, :version, nextval('article_rev'))
                ON CONFLICT (id) DO UPDATE SET
                    region = excluded.region, category = excluded.category, title = excluded.title,
                    summary = excluded.summary, url = excluded.url, published_at = excluded.published_at,
                    image_url = excluded.image_url, version = excluded.version,
                    -- a revision taken now, under the row's lock: newer than any change committed before it (a
                    -- thumbnail update between this statement's start and the lock must not end up "newer")
                    rev = nextval('article_rev'),
                    updated_at = now(),
                    -- thumbnails made inline come with the event; others stay while the image is the same one
                    thumbnails = CASE WHEN excluded.thumbnails IS NOT NULL THEN excluded.thumbnails
                                      WHEN articles.image_url IS DISTINCT FROM excluded.image_url THEN NULL
                                      ELSE articles.thumbnails END
                WHERE articles.version < excluded.version
                RETURNING""" + " " + COLUMNS)
                .param("id", e.id()).param("publisher", e.publisherId()).param("region", e.region())
                .param("category", e.category()).param("title", e.title()).param("summary", e.summary())
                .param("url", e.url()).param("published", Timestamp.from(e.publishedAt()))
                .param("image", e.imageUrl())
                .param("thumbs", e.thumbnails() == null ? null : json.writeValueAsString(e.thumbnails()))
                .param("version", e.version())
                .query((rs, n) -> view(rs))
                .optional();
    }

    private record Stored(int version, String imageUrl) {
    }

    /** What applying a thumbnail event did. */
    public enum ThumbnailOutcome { APPLIED, STALE, ARTICLE_NOT_YET_HERE }

    /**
     * Stores thumbnails if they are for the article's current image. If this service hasn't yet received the
     * article version they were made for, or the article arrived just after the update looked for it, the caller
     * retries; only thumbnails of an image the article no longer has are stale.
     */
    public ThumbnailOutcome applyThumbnails(ThumbnailEvent e) {
        var updated = jdbc.sql("""
                UPDATE articles SET thumbnails = :thumbs::jsonb, rev = nextval('article_rev'), updated_at = now()
                WHERE id = :id AND image_url = :image AND version >= :version""")
                .param("thumbs", json.writeValueAsString(e.thumbnails())).param("id", e.articleId())
                .param("image", e.imageUrl()).param("version", e.articleVersion())
                .update();
        if (updated == 1) {
            return ThumbnailOutcome.APPLIED;
        }
        var stored = jdbc.sql("SELECT version, image_url FROM articles WHERE id = :id").param("id", e.articleId())
                .query((rs, n) -> new Stored(rs.getInt("version"), rs.getString("image_url"))).optional();
        if (stored.isEmpty() || stored.get().version() < e.articleVersion()
                || Objects.equals(stored.get().imageUrl(), e.imageUrl())) {
            return ThumbnailOutcome.ARTICLE_NOT_YET_HERE;    // or it just arrived: the retry will apply them
        }
        return ThumbnailOutcome.STALE;
    }

    public Optional<ArticleView> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM articles WHERE id = :id").param("id", id)
                .query((rs, n) -> view(rs)).optional();
    }

    public Optional<String> link(UUID id) {
        return jdbc.sql("SELECT url FROM articles WHERE id = :id").param("id", id).query(String.class).optional();
    }

    /** How many articles of a region this copy holds. */
    public int count(String region) {
        return jdbc.sql("SELECT count(*) FROM articles WHERE region = :region").param("region", region)
                .query(Integer.class).single();
    }

    public List<String> regions() {
        return jdbc.sql("SELECT DISTINCT region FROM articles ORDER BY region").query(String.class).list();
    }

    // ── Feed pages (episode 2). Every one walks the articles_feed index, newest first. ──

    /** ❌ Page by position: skips {@code offset} rows, which move whenever an article is added above them. */
    public List<ArticleView> pageByOffset(String region, int limit, int offset) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM articles WHERE region = :region
                ORDER BY published_at DESC, id DESC LIMIT :limit OFFSET :offset""")
                .param("region", region).param("limit", limit).param("offset", offset)
                .query((rs, n) -> view(rs)).list();
    }

    /** The first page: the newest articles. */
    public List<ArticleView> firstPage(String region, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM articles WHERE region = :region
                ORDER BY published_at DESC, id DESC LIMIT :limit""")
                .param("region", region).param("limit", limit)
                .query((rs, n) -> view(rs)).list();
    }

    /** ❌ Page by time: everything strictly older than the last article seen; its same-second neighbours too. */
    public List<ArticleView> pageBefore(String region, int limit, Instant before) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM articles WHERE region = :region AND published_at < :before
                ORDER BY published_at DESC, id DESC LIMIT :limit""")
                .param("region", region).param("limit", limit).param("before", Timestamp.from(before))
                .query((rs, n) -> view(rs)).list();
    }

    /** ✅ Page by key: everything after the last article seen, in (published_at, id) order. Each row once. */
    public List<ArticleView> pageAfter(String region, int limit, Instant publishedAt, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM articles WHERE region = :region AND (published_at, id) < (:at, :id)
                ORDER BY published_at DESC, id DESC LIMIT :limit""")
                .param("region", region).param("limit", limit).param("at", Timestamp.from(publishedAt))
                .param("id", id)
                .query((rs, n) -> view(rs)).list();
    }

    private ArticleView view(ResultSet rs) throws SQLException {
        var thumbs = rs.getString("thumbnails");
        return new ArticleView(rs.getObject("id", UUID.class), rs.getString("publisher_id"), rs.getString("region"),
                rs.getString("category"), rs.getString("title"), rs.getString("summary"), rs.getString("url"),
                instant(rs, "published_at"),
                thumbs == null ? null : json.readValue(thumbs, new TypeReference<Map<String, String>>() { }),
                rs.getInt("version"), rs.getLong("rev"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
