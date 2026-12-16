package com.engineeringwithspringboot.newsaggregator.systemtests.ep07b;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Thumbnails in the database, served by media-service: image bytes in rows, WAL and backups, and every view of
 * every thumbnail is a database read through the application.
 */
@Tag("known-broken")
class DbBlobTest extends ThumbnailStoreContract {

    @Override
    protected String store() {
        return "db-blob";
    }
}
