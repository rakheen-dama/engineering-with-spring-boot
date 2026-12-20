package com.engineeringwithspringboot.newsfeed.gateway;

import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.http.client.HttpComponentsClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The client the gateway forwards requests with: Apache HttpClient, which Spring Boot uses when it is on the classpath.
 * The JDK's sent the first request after a service was restarted into a connection the old instance had closed, and
 * nothing at the edge sends a post again ({@code GatewayRestartTest}). As in system-designs/strava, where the story is
 * longer. Its defaults are those of a browser, not of a proxy.
 */
@Configuration
class ProxyClient {

    private static final int CONNECTIONS = 1_000;

    @Bean
    ClientHttpRequestFactoryBuilderCustomizer<HttpComponentsClientHttpRequestFactoryBuilder> passesThrough() {
        return builder -> builder
                .withHttpClientCustomizer(ProxyClient::changeNothing)
                // The default is 5 connections to a service: the sixth request would wait.
                .withConnectionManagerCustomizer(pool -> pool
                        .setMaxConnPerRoute(CONNECTIONS).setMaxConnTotal(CONNECTIONS))
                // Look whether the service has closed a connection before using it again, not only after 2 s of rest.
                .withConnectionConfigCustomizer(connection -> connection
                        .setValidateAfterInactivity(TimeValue.ZERO_MILLISECONDS))
                .withDefaultRequestConfigCustomizer(request -> request
                        .setConnectionRequestTimeout(Timeout.ofSeconds(2)));
    }

    private static void changeNothing(HttpClientBuilder client) {
        client.disableCookieManagement()          // one store for all: one caller's cookie went to the next
                .disableAutomaticRetries()        // nothing is retried at the edge
                .disableContentCompression()      // a compressed answer stays as it is
                .evictIdleConnections(TimeValue.ofSeconds(10));      // before Tomcat closes them, after 20 s
    }
}
