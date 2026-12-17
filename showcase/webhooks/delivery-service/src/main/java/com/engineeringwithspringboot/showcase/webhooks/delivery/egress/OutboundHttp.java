package com.engineeringwithspringboot.showcase.webhooks.delivery.egress;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.concurrent.Cancellable;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.util.Timeout;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The client for calls to merchant URLs: bounded timeouts, no redirects (a 3xx is a failure), no automatic retries,
 * no cookies. The timeout is also the deadline of the whole call: HttpClient's own timeouts bound each wait, so an
 * endpoint that answers a byte at a time could otherwise hold a worker indefinitely (review of #63). At the deadline
 * the request is cancelled, which closes its connection and fails the call.
 */
public final class OutboundHttp {

    /** Cancels calls that reach their deadline. A cancel after the call ended does nothing. */
    private static final ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("outbound-deadlines").daemon().factory());

    private OutboundHttp() {
    }

    /**
     * @param dns     how names become addresses: the guarded resolver, so every connection's address is checked
     * @param timeout the connect and read timeouts, and the deadline of each whole call
     */
    public static RestClient client(DnsResolver dns, Duration timeout, int maxPerRoute) {
        var t = Timeout.of(timeout);
        var connections = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(dns)
                .setMaxConnTotal(Math.max(200, maxPerRoute))
                .setMaxConnPerRoute(maxPerRoute)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(t).setSocketTimeout(t).build());
        var client = HttpClients.custom()
                .setConnectionManager(connections.build())
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(t).build())
                .disableRedirectHandling()
                .disableCookieManagement()     // one client for every merchant: nobody's cookies are kept
                .disableAutomaticRetries()
                .build();
        long deadlineMillis = timeout.toMillis();
        var requests = new HttpComponentsClientHttpRequestFactory(client) {
            @Override
            protected void postProcessHttpRequest(ClassicHttpRequest request) {
                if (request instanceof Cancellable call) {
                    DEADLINES.schedule(call::cancel, deadlineMillis, TimeUnit.MILLISECONDS);
                }
            }
        };
        return RestClient.builder().requestFactory(requests).build();
    }
}
