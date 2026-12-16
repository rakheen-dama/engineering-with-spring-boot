package com.engineeringwithspringboot.newsaggregator.media.store;

import com.engineeringwithspringboot.newsaggregator.media.MediaProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 7b. The thumbnails' bytes in the database, served by this service ({@code GET /thumbnails/...}).
 * One place for everything; but every thumbnail is tens of kilobytes of rows, WAL, buffer cache and backup, and
 * every view is a database read through the application. The source calls it too bad to draw: here it is measured.
 */
@Component
@ConditionalOnProperty(name = "media.store", havingValue = "db-blob")
class DbBlobStore implements ThumbnailStore {

    private final JdbcClient jdbc;
    private final MediaProperties properties;

    DbBlobStore(JdbcClient jdbc, MediaProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Override
    public Map<String, String> save(UUID articleId, String contentHash, Map<String, byte[]> sizes) {
        var urls = new LinkedHashMap<String, String>();
        sizes.forEach((size, bytes) -> {
            jdbc.sql("""
                    INSERT INTO thumbnail_blobs (article_id, size, bytes) VALUES (:id, :size, :bytes)
                    ON CONFLICT (article_id, size) DO UPDATE SET bytes = excluded.bytes""")
                    .param("id", articleId).param("size", size).param("bytes", bytes).update();
            urls.put(size, properties.publicUrl() + "/thumbnails/" + articleId + "/" + size);
        });
        return urls;
    }
}
