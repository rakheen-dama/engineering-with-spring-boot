package com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.hc.client5.http.DnsResolver;

/**
 * Puts a time limit on every DNS lookup. HttpClient's connect and response timeouts start after the name is resolved,
 * and the system resolver can take seconds over a name that doesn't exist (a pod's search domains are tried one by
 * one). Past the limit the caller gets an {@link UnknownHostException}; the lookup itself runs on to its end on a
 * virtual thread, and its answer is dropped.
 */
public final class BoundedDnsResolver implements DnsResolver {

    /** The lookup took longer than the limit. An UnknownHostException, because that is what a DnsResolver may throw. */
    public static final class LookupTimedOut extends UnknownHostException {
        LookupTimedOut(String host, Duration limit) {
            super(host + " did not resolve within " + limit.toMillis() + " ms");
        }
    }

    private static final ExecutorService LOOKUPS = Executors.newVirtualThreadPerTaskExecutor();

    private final DnsResolver network;
    private final Duration limit;

    public BoundedDnsResolver(DnsResolver network, Duration limit) {
        this.network = network;
        this.limit = limit;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        var lookup = LOOKUPS.submit(() -> network.resolve(host));
        try {
            return lookup.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            lookup.cancel(true);
            throw new LookupTimedOut(host, limit);
        } catch (InterruptedException e) {
            lookup.cancel(true);
            Thread.currentThread().interrupt();
            throw new UnknownHostException(host + ": interrupted");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof UnknownHostException unknown) {
                throw unknown;
            }
            throw (UnknownHostException) new UnknownHostException(host + ": " + e.getCause()).initCause(e.getCause());
        }
    }

    @Override
    public String resolveCanonicalHostname(String host) throws UnknownHostException {
        return network.resolveCanonicalHostname(host);
    }
}
