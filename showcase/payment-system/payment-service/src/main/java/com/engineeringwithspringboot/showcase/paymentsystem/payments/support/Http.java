package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Clients whose timeout is a deadline for the whole call, the body included (contracts/README.md). Nothing is retried. */
public final class Http {

    private Http() {
    }

    public static RestClient client(RestClient.Builder builder, URI baseUrl, Duration connectTimeout, Duration deadline) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout).build());
        requests.setReadTimeout(deadline);
        return builder.clone().baseUrl(baseUrl.toString()).requestFactory(requests).build();
    }
}
