package com.engineeringwithspringboot.newsaggregator.publishers;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param baseUrl where the aggregator reaches this stand-in (feed, image and hub URLs are built from it)
 * @param imageHoldMax how long a held image request waits at most before it is answered anyway
 * @param demo the compose demo: publishers that register themselves with ingestion and keep publishing
 */
@ConfigurationProperties("publishers")
public record PublishersProperties(URI baseUrl, Duration imageHoldMax, Demo demo) {

    public record Demo(boolean enabled, URI ingestionUrl, Duration interval) {
    }
}
