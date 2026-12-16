package com.engineeringwithspringboot.paymentsystem.payments;

import java.net.URI;
import java.time.Duration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Every call to another service has a timeout: 1 s to connect, {@code readTimeout} for the answer. */
public final class Http {

    private Http() {
    }

    /** {@code builder} is Boot's, so the client is observed: the call carries the trace ({@code traceparent}). */
    public static RestClient client(RestClient.Builder builder, URI baseUrl, Duration readTimeout) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(1));
        requests.setReadTimeout(readTimeout);
        return builder.clone().baseUrl(baseUrl.toString()).requestFactory(requests).build();
    }
}
