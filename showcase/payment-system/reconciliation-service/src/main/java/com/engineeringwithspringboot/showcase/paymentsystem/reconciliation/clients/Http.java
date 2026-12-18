package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ReconciliationProperties;
import java.net.http.HttpClient;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** A client for one service: its address, our token there, and a deadline on the whole call, the body included. */
final class Http {

    private Http() {
    }

    static RestClient client(RestClient.Builder builder, ReconciliationProperties.Service service) {
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(service.connectTimeout()).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(service.timeout());
        return builder.clone().baseUrl(service.url().toString()).requestFactory(requests)
                .defaultHeader("X-Caller-Token", service.token()).build();
    }
}
