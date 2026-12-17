package com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress;

import java.time.Duration;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The client for calls to merchant URLs: bounded timeouts, no redirects (a 3xx is a failure), no automatic retries,
 * no cookies.
 */
public final class OutboundHttp {

    private OutboundHttp() {
    }

    /** @param dns how names become addresses: the guarded resolver, so every connection's address is checked */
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
        return RestClient.builder().requestFactory(new HttpComponentsClientHttpRequestFactory(client)).build();
    }
}
