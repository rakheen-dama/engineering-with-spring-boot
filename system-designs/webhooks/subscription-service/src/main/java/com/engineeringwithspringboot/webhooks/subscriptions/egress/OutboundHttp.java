package com.engineeringwithspringboot.webhooks.subscriptions.egress;

import java.time.Duration;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SchemePortResolver;
import org.apache.hc.client5.http.io.HttpClientConnectionOperator;
import org.apache.hc.client5.http.impl.io.DefaultHttpClientConnectionOperator;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.URIScheme;
import org.apache.hc.core5.http.config.RegistryBuilder;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.io.DetachedSocketFactory;
import org.apache.hc.core5.util.Timeout;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The client for calls to customer URLs: bounded timeouts, no redirects (a 3xx is a failure), no automatic retries,
 * no cookies.
 */
public final class OutboundHttp {

    private OutboundHttp() {
    }

    /**
     * @param dns     how names become addresses (guarded or not)
     * @param sockets how sockets are made; null for plain sockets. Only the system tests pass one: their stand-in
     *                for the internet routes the public-looking addresses of test names to local servers.
     */
    public static RestClient client(DnsResolver dns, DetachedSocketFactory sockets, Duration timeout, int maxPerRoute) {
        var t = Timeout.of(timeout);
        var connections = (sockets == null ? PoolingHttpClientConnectionManagerBuilder.create() : withSockets(sockets))
                .setDnsResolver(dns)
                .setMaxConnTotal(Math.max(200, maxPerRoute))
                .setMaxConnPerRoute(maxPerRoute)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(t).setSocketTimeout(t).build());
        var client = HttpClients.custom()
                .setConnectionManager(connections.build())
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(t).build())
                .disableRedirectHandling()
                .disableCookieManagement()     // one client for every customer: nobody's cookies are kept
                .disableAutomaticRetries()
                .build();
        return RestClient.builder().requestFactory(new HttpComponentsClientHttpRequestFactory(client)).build();
    }

    /** A connection manager whose sockets come from {@code sockets} (HttpClient 5.6 has no setter for it). */
    private static PoolingHttpClientConnectionManagerBuilder withSockets(DetachedSocketFactory sockets) {
        return new PoolingHttpClientConnectionManagerBuilder() {
            @Override
            protected HttpClientConnectionOperator createConnectionOperator(SchemePortResolver ports, DnsResolver dns,
                                                                            TlsSocketStrategy tls) {
                var strategy = tls != null ? tls : DefaultClientTlsStrategy.createDefault();
                return new DefaultHttpClientConnectionOperator(sockets, ports, dns,
                        RegistryBuilder.<TlsSocketStrategy>create().register(URIScheme.HTTPS.id, strategy).build());
            }
        };
    }
}
