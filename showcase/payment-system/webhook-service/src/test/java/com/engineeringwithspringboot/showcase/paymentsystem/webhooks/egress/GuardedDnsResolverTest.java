package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.Test;

class GuardedDnsResolverTest {

    /** A network where names resolve to whatever the test says (DNS rebinding included). */
    private static DnsResolver network(Map<String, String> names) {
        return new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) {
                return new InetAddress[] {InetAddress.ofLiteral(names.get(host))};
            }

            @Override
            public String resolveCanonicalHostname(String host) {
                return host;
            }
        };
    }

    @Test
    void refusesANameThatResolvesInsideTheNetwork() {
        var dns = new GuardedDnsResolver(network(Map.of("rebound.example", "169.254.169.254")),
                new EgressPolicy(List.of()));

        assertThatThrownBy(() -> dns.resolve("rebound.example"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class)
                .hasMessageContaining("internal address")
                .hasMessageNotContaining("169.254");          // which address stays on this side
    }

    @Test
    void letsPublicAddressesAndTheAllowedPortThrough() throws Exception {
        var dns = new GuardedDnsResolver(network(Map.of("shop.example", "93.184.215.14", "merchant-app", "10.0.0.7")),
                new EgressPolicy(List.of("merchant-app:31140")));

        assertThat(dns.resolve("shop.example")).hasSize(1);
        assertThat(dns.resolve("merchant-app", 31140)).hasSize(1);
        assertThatThrownBy(() -> dns.resolve("merchant-app", 31156)).isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
    }

    @Test
    void knowsTheInternalRanges() {
        for (var internal : List.of("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.169.254",
                "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1", "64:ff9b::a9fe:a9fe", "2002:a9fe:a9fe::1")) {
            assertThat(EgressPolicy.internal(InetAddress.ofLiteral(internal))).as(internal).isTrue();
        }
        for (var external : List.of("93.184.215.14", "8.8.8.8", "2606:4700:4700::1111")) {
            assertThat(EgressPolicy.internal(InetAddress.ofLiteral(external))).as(external).isFalse();
        }
    }
}
