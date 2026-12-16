package com.engineeringwithspringboot.newsaggregator.systemtests.support;

import com.engineeringwithspringboot.newsaggregator.feed.FeedApplication;
import com.engineeringwithspringboot.newsaggregator.gateway.GatewayApplication;
import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionApplication;
import com.engineeringwithspringboot.newsaggregator.media.MediaApplication;
import com.engineeringwithspringboot.newsaggregator.publishers.PublishersApplication;

/** The design's services (and the publishers stand-in), in the order they start. */
public enum Service {

    PUBLISHERS(PublishersApplication.class, PublishersApplication.CONFIG_NAME, null),
    INGESTION(IngestionApplication.class, IngestionApplication.CONFIG_NAME, "ingestion"),
    MEDIA(MediaApplication.class, MediaApplication.CONFIG_NAME, "media"),
    FEED(FeedApplication.class, FeedApplication.CONFIG_NAME, "feed"),
    GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME, null);

    final Class<?> main;
    final String configName;
    /** Its database and user (postgres/init.sql), or null. */
    final String database;

    Service(Class<?> main, String configName, String database) {
        this.main = main;
        this.configName = configName;
        this.database = database;
    }
}
