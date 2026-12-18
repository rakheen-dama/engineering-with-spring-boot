package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress.BoundedDnsResolver.LookupTimedOut;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress.EgressPolicy;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress.GuardedDnsResolver;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress.GuardedDnsResolver.BlockedAddressException;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.routing.RoutingSupport;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

/**
 * Posts to addresses merchants chose. Each connection's address is checked as it is made ({@link GuardedDnsResolver}).
 * No redirects, retries, cookies or decompression, and none of our trace headers: this client isn't instrumented.
 * <p>
 * The timeout is a deadline for the whole call. HttpClient's own timeouts bound each wait, so a shop that answers a byte
 * at a time could hold a worker for hours; at the deadline the call is cancelled, which closes its connection.
 */
@Component
class WebhookClient {

    /** More of an answer than this isn't read; the status has said it all. */
    private static final int READ_LIMIT = 64 * 1024;

    private final CloseableHttpClient http;
    private final Duration connectTimeout;
    private final Duration timeout;
    private final ScheduledThreadPoolExecutor deadlines;

    WebhookClient(DnsResolver network, EgressPolicy policy, WebhooksProperties properties) {
        this.connectTimeout = properties.connectTimeout();
        this.timeout = properties.timeout();
        this.deadlines = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().name("webhook-deadlines").daemon().factory());
        this.deadlines.setRemoveOnCancelPolicy(true);
        var connections = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(new GuardedDnsResolver(network, policy))
                .setMaxConnTotal(properties.workers()).setMaxConnPerRoute(properties.workers())
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.of(connectTimeout))
                        .setSocketTimeout(Timeout.of(timeout)).build())
                .build();
        this.http = HttpClients.custom().setConnectionManager(connections)
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(Timeout.of(timeout))
                        .setProtocolUpgradeEnabled(false).build())
                .setUserAgent("Copperbell-Webhooks/1")
                .evictIdleConnections(TimeValue.ofSeconds(30))
                .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().disableAuthCaching()
                .disableContentCompression()
                .build();
    }

    Outcome post(String url, String eventId, byte[] body, String secret) {
        var at = Instant.now();
        long start = System.nanoTime();
        var expired = new AtomicBoolean();
        var post = new HttpPost(URI.create(url));
        post.setHeader("Copperbell-Signature", Signature.header(secret, at, body));
        post.setHeader("Copperbell-Event-Id", eventId);
        post.setEntity(new ByteArrayEntity(body, ContentType.create("application/json")));
        var deadline = deadlines.schedule(() -> {
            expired.set(true);
            post.cancel();
        }, timeout.toMillis(), TimeUnit.MILLISECONDS);
        try (var response = http.executeOpen(RoutingSupport.determineHost(post), post, null)) {
            readToTheEnd(response);
            return new Outcome(at, millisSince(start), response.getCode(), null);
        } catch (IOException | HttpException | RuntimeException e) {
            return new Outcome(at, millisSince(start), null, expired.get() ? noAnswer() : describe(e));
        } finally {
            deadline.cancel(false);
        }
    }

    /** The answer counts once it is complete. Read to its end, the connection can be used again; else it is closed. */
    private static void readToTheEnd(ClassicHttpResponse response) throws IOException {
        if (response.getEntity() == null) {
            return;
        }
        var in = response.getEntity().getContent();
        var buffer = new byte[8 * 1024];
        int total = 0;
        for (int n = in.read(buffer); n >= 0 && total < READ_LIMIT; n = in.read(buffer)) {
            total += n;
        }
    }

    /** Our own words only: an exception's message can quote what the shop sent. */
    private String describe(Exception e) {
        return switch (e) {
            case BlockedAddressException blocked -> "not sent: the host resolves to an internal address";
            case LookupTimedOut slow -> "the host name did not resolve in time";
            case UnknownHostException unknown -> "the host name does not resolve";
            case ConnectTimeoutException slow -> "no connection within " + seconds(connectTimeout);
            case SocketTimeoutException slow -> noAnswer();
            case ConnectException refused -> "connection refused";
            case SSLException tls -> "no secure connection (TLS)";
            default -> "the connection broke, or the answer wasn't HTTP";
        };
    }

    private String noAnswer() {
        return "no complete answer within " + seconds(timeout);
    }

    private static String seconds(Duration duration) {
        return duration.toMillis() % 1000 == 0 ? duration.toSeconds() + " s" : duration.toMillis() + " ms";
    }

    private static long millisSince(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    @PreDestroy
    void close() throws IOException {
        deadlines.shutdownNow();
        http.close();
    }
}
