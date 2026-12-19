package com.engineeringwithspringboot.strava.gateway;

import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * The client the gateway forwards requests with. It takes the whole body of a write into memory before sending it on,
 * instead of passing it through piece by piece.
 *
 * <p>Passed through, about one upload of 30 KB in 2,500 stopped halfway and became a 504: the thread writing the body
 * was parked in Spring's {@code OutputStreamPublisher}, waiting for the JDK's HttpClient to ask for more (Spring
 * Framework 7.1.0, Java 25; README, "A stall in the gateway"). A body in one piece never waits for a second request.
 * Bodies are small here, and {@link Routes} limits them. Reads are still passed through.
 */
@Configuration
class ProxyClient {

    @Bean
    RestClientCustomizer wholeBodies() {
        return client -> client.bufferContent((uri, method) -> !HttpMethod.GET.equals(method));
    }
}
