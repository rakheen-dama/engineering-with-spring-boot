package com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.Test;

/** QA 2026-12-17 (k3d) O2: a name that didn't resolve held a request for 4.1 s; no lookup may take longer than its bound. */
class BoundedDnsResolverTest {

    private static DnsResolver network(Duration delay, String address) {
        return new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (address == null) {
                    throw new UnknownHostException(host);
                }
                return new InetAddress[] {InetAddress.ofLiteral(address)};
            }

            @Override
            public String resolveCanonicalHostname(String host) {
                return host;
            }
        };
    }

    @Test
    void aSlowLookupFailsAtTheBound() {
        var dns = new BoundedDnsResolver(network(Duration.ofSeconds(5), "93.184.215.14"), Duration.ofMillis(200));

        long t0 = System.nanoTime();
        assertThatThrownBy(() -> dns.resolve("slow.example"))
                .isInstanceOf(BoundedDnsResolver.LookupTimedOut.class)
                .isInstanceOf(UnknownHostException.class)
                .hasMessageContaining("slow.example");
        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void aFastAnswerOrAFastFailurePassesThrough() throws Exception {
        assertThat(new BoundedDnsResolver(network(Duration.ZERO, "93.184.215.14"), Duration.ofSeconds(1))
                .resolve("shop.example")).hasSize(1);
        assertThatThrownBy(() -> new BoundedDnsResolver(network(Duration.ZERO, null), Duration.ofSeconds(1))
                .resolve("nowhere.example"))
                .isInstanceOf(UnknownHostException.class)
                .isNotInstanceOf(BoundedDnsResolver.LookupTimedOut.class);
    }
}
