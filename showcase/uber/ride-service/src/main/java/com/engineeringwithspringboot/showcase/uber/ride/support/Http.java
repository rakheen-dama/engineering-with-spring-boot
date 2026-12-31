package com.engineeringwithspringboot.showcase.uber.ride.support;

import com.engineeringwithspringboot.showcase.uber.ride.RideProperties.Peer;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** A client for another service: its address, our token there, 1 s to connect, and a limit on the whole answer. */
public final class Http {

    private Http() {
    }

    public static RestClient client(RestClient.Builder builder, Peer peer, Duration answer) {
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(1)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(answer);
        return builder.clone().baseUrl(peer.url().toString()).requestFactory(requests)
                .defaultHeader("X-Caller-Token", peer.token()).build();
    }
}
