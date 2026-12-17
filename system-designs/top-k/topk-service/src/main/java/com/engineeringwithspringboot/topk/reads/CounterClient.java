package com.engineeringwithspringboot.topk.reads;

import java.util.concurrent.atomic.AtomicLong;
import java.net.http.HttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * counter-service's {@code /internal/top-k}. Connect and read timeouts on every call, and no retry: a retry would
 * send a second expensive query to shards that are already too slow to answer the first.
 */
@Component
class CounterClient {

    private static final Logger log = LoggerFactory.getLogger(CounterClient.class);

    private final RestClient http;
    private final AtomicLong calls = new AtomicLong();

    CounterClient(RestClient.Builder builder, TopKProperties properties) {
        var counter = properties.counter();
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(counter.connectTimeout()).build());
        requests.setReadTimeout(counter.readTimeout());
        this.http = builder.baseUrl(counter.url().toString()).requestFactory(requests).build();
    }

    TopK topK(Window window, int k) {
        calls.incrementAndGet();
        try {
            return http.get().uri("/internal/top-k?window={w}&k={k}", window.key, k).retrieve().body(TopK.class);
        } catch (RestClientException e) {
            // The cause (host, port, path) stays in the log: readers are told only that there is no answer now.
            log.warn("counter-service call failed for {}: {}", window.key, e.toString());
            throw new Reads.Unavailable("top-k unavailable; try again shortly", e);
        }
    }

    long calls() {
        return calls.get();
    }
}
