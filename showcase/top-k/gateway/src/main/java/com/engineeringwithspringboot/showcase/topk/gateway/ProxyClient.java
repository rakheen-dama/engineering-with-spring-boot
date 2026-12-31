package com.engineeringwithspringboot.showcase.topk.gateway;

import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.http.client.HttpComponentsClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The client the gateway forwards requests with: Apache HttpClient, which Spring Boot uses when it is on the classpath,
 * instead of the JDK's. With the JDK's, about one body of 30 KB or more in a few thousand stopped halfway and became a
 * 504, and left a thread behind (a missed wake-up in Spring's {@code OutputStreamPublisher}, spring-framework#37905,
 * open as of 7.1.1). This one writes a body on the request's own thread, as it comes in, so nothing is held in memory.
 *
 * <p>Its defaults are those of a browser, not of a proxy.
 */
@Configuration
class ProxyClient {

    private static final int CONNECTIONS = 1_000;

    @Bean
    ClientHttpRequestFactoryBuilderCustomizer<HttpComponentsClientHttpRequestFactoryBuilder> passesThrough(
            ExchangeDeadline deadline, ReadTimeouts readTimeouts) {
        return builder -> builder
                .withHttpClientCustomizer(client -> changeNothing(client).addExecInterceptorFirst("read-timeouts", readTimeouts)
                        .addExecInterceptorFirst("deadline", deadline))
                // The default is 5 connections to a service: the sixth request would wait.
                .withConnectionManagerCustomizer(pool -> pool
                        .setMaxConnPerRoute(CONNECTIONS).setMaxConnTotal(CONNECTIONS)
                        .setDnsResolver(new Copies()))                     // copies of a service share the work
                // Look whether the service has closed a connection before using it again. By default only after 2 s of
                // rest, and after a restart each request sent into an old connection fails (nothing sends it again).
                // A connection lives 30 s at most, so that a copy that was started later gets its share of the busy ones.
                .withConnectionConfigCustomizer(connection -> connection
                        .setValidateAfterInactivity(TimeValue.ZERO_MILLISECONDS)
                        .setTimeToLive(TimeValue.ofSeconds(30)))
                .withDefaultRequestConfigCustomizer(request -> request
                        .setConnectionRequestTimeout(Timeout.ofSeconds(2)));
    }

    private static HttpClientBuilder changeNothing(HttpClientBuilder client) {
        return client.disableCookieManagement()          // one store for all: one caller's cookie went to the next
                .disableAutomaticRetries()        // nothing is retried at the edge
                .disableContentCompression()      // a compressed answer stays as it is
                .evictIdleConnections(TimeValue.ofSeconds(10));      // before Tomcat closes them, after 20 s
    }
}
