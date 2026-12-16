package com.engineeringwithspringboot.newsaggregator.ingestion.egress;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import io.micrometer.context.ContextSnapshotFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;

/**
 * What this service may call in the outside world. Feed and hub URLs come from publishers (a hub URL from the feed
 * itself), so a hostile feed could point us at an internal address (SSRF). A URL must be http(s), and its host may not
 * resolve to a loopback, private, link-local or multicast address, unless it is one of {@code
 * ingestion.egress.allowed-hosts}: exact {@code host:port} pairs (the stand-in, on this machine or the compose
 * network), so an exemption never opens every port of a host. Redirects are not followed: a redirect could lead
 * anywhere. The check happens before the request, so DNS rebinding between the check and the connection is not covered;
 * the webhooks design's episode 10 shows the connect-time check.
 */
@Component
public class Egress {

    /** A URL this service won't call. */
    public static final class Refused extends RuntimeException {
        Refused(String message) {
            super(message);
        }
    }

    private final Set<String> allowedHosts;

    Egress(IngestionProperties properties) {
        this.allowedHosts = properties.egress().allowedHosts().stream().map(h -> h.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    public URI check(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new Refused("not a URL: " + url);
        }
        var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) {
            throw new Refused("not an http(s) URL: " + url);
        }
        int port = uri.getPort() != -1 ? uri.getPort() : scheme.equals("https") ? 443 : 80;
        if (allowedHosts.contains(uri.getHost().toLowerCase(Locale.ROOT) + ":" + port)) {
            return uri;
        }
        try {
            for (var address : InetAddress.getAllByName(uri.getHost())) {
                if (internal(address)) {
                    throw new Refused(uri.getHost() + " resolves to an internal address (" + address + ")");
                }
            }
        } catch (UnknownHostException e) {
            throw new Refused("unknown host " + uri.getHost());
        }
        return uri;
    }

    static boolean internal(InetAddress address) {
        var bytes = address.getAddress();
        return address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()
                || address instanceof Inet6Address && (bytes[0] & 0xFE) == 0xFC                       // fc00::/7
                // 100.64.0.0/10, shared address space (RFC 6598): carrier NAT, and cloud metadata services such as
                // Alibaba Cloud's 100.100.100.200; none of the checks above covers it.
                || bytes.length == 4 && (bytes[0] & 0xFF) == 100 && (bytes[1] & 0xC0) == 0x40;
    }

    /** A request factory with these timeouts that doesn't follow redirects. */
    public static SimpleClientHttpRequestFactory noRedirects(Duration timeout) {
        var requests = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        requests.setConnectTimeout(timeout);
        requests.setReadTimeout(timeout);
        return requests;
    }

    /** Reads a response body up to {@code maxBytes + 1} bytes (more means "too large": check the length). */
    public static byte[] read(InputStream body, int maxBytes) throws IOException {
        return body.readNBytes(maxBytes + 1);
    }

    /**
     * Runs {@code work} (a request and the read of its body) on a virtual thread and waits at most {@code total}.
     * At the deadline the thread is interrupted: blocking socket I/O on a virtual thread is interruptible (the socket
     * is closed), so a server that drips a byte just inside every read timeout, or holds back the end of the body,
     * can't keep the caller (a poll, a Kafka listener) past the deadline.
     */
    public static <T> T within(Duration total, Callable<T> work) {
        // The caller's trace (and any other thread-local context) goes with the work to its thread.
        var task = new FutureTask<>(ContextSnapshotFactory.builder().build().captureAll().wrap(work));
        Thread.ofVirtual().name("egress").start(task);
        try {
            return task.get(total.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new DeadlineExceeded("no complete response within " + total);
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new DeadlineExceeded("interrupted");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException runtime ? runtime
                    : new IllegalStateException(e.getCause());
        }
    }

    /** A response that didn't come, whole, in time. */
    public static final class DeadlineExceeded extends RuntimeException {
        DeadlineExceeded(String message) {
            super(message);
        }
    }
}
