package com.engineeringwithspringboot.newsaggregator.media;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param store episode 7b: where thumbnails live and what their URLs are
 * @param publicUrl how readers reach this service (through the gateway), for the db-blob ❌ option's URLs
 * @param fetchTimeout connect and read timeout for an image request
 * @param attempts tries per image (with a doubling pause from 500 ms) before it is marked failed
 * @param maxImageBytes larger images are refused
 */
@ConfigurationProperties("media")
public record MediaProperties(Topics topics, String group, long relayIntervalMs, Store store, URI publicUrl,
                              Duration fetchTimeout, int attempts, int maxImageBytes, Storage storage,
                              Egress egress) {

    public record Topics(String articles, String thumbnails) {
    }

    /** Episode 7b. */
    public enum Store { DB_BLOB, BY_ARTICLE_KEY, CONTENT_HASH }

    /** @param allowedHosts {@code host:port} pairs that may be internal addresses: the publishers stand-in (Egress) */
    public record Egress(List<String> allowedHosts) {
    }

    /** @param publicBaseUrl the edge cache in front of the bucket: thumbnail URLs start with it */
    public record Storage(URI endpoint, String region, String bucket, String accessKey, String secretKey,
                          URI publicBaseUrl) {
    }
}
