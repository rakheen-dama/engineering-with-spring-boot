package com.engineeringwithspringboot.strava.systemtests.support;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.client.JdkClientHttpRequestFactory;

/** The tests' HTTP calls have timeouts too: a service that stops answering fails the test instead of hanging it. */
public final class Http {

    public static final Duration CONNECT = Duration.ofSeconds(5);
    public static final Duration READ = Duration.ofSeconds(30);

    private Http() {
    }

    public static JdkClientHttpRequestFactory timeouts() {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(CONNECT).build());
        requests.setReadTimeout(READ);
        return requests;
    }
}
