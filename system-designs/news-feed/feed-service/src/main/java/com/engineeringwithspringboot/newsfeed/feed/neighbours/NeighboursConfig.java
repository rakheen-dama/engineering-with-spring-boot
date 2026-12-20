package com.engineeringwithspringboot.newsfeed.feed.neighbours;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import java.net.URI;
import java.time.Duration;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * Every call to another service has a timeout, shorter the less the page depends on it. None is retried here. A
 * connection is checked before it is used again, so that a restart of the other service doesn't fail the next calls.
 */
@Configuration
class NeighboursConfig {

    private static final int CONNECTIONS = 500;

    @Bean
    Posts posts(RestClient.Builder http, FeedProperties properties) {
        var s = properties.services();
        return new Posts(client(http, s.posts(), s, s.optionalTimeout()), client(http, s.posts(), s, s.postsTimeout()),
                client(http, s.posts(), s, s.bulkTimeout()));
    }

    @Bean
    Follows follows(RestClient.Builder http, FeedProperties properties) {
        var s = properties.services();
        return new Follows(client(http, s.follows(), s, s.optionalTimeout()),
                client(http, s.follows(), s, s.bulkTimeout()));
    }

    private static RestClient client(RestClient.Builder http, URI service, FeedProperties.Services services,
                                     Duration timeout) {
        return http.clone().baseUrl(service.toString())
                .requestFactory(ClientHttpRequestFactoryBuilder.httpComponents()
                        .withHttpClientCustomizer(HttpClientBuilder::disableAutomaticRetries)
                        .withConnectionManagerCustomizer(pool -> pool
                                .setMaxConnPerRoute(CONNECTIONS).setMaxConnTotal(CONNECTIONS))
                        .withConnectionConfigCustomizer(connection -> connection
                                .setValidateAfterInactivity(TimeValue.ZERO_MILLISECONDS))
                        .withDefaultRequestConfigCustomizer(request -> request
                                .setConnectionRequestTimeout(Timeout.of(timeout)))
                        .build(HttpClientSettings.defaults().withTimeouts(services.connectTimeout(), timeout)))
                .build();
    }
}
