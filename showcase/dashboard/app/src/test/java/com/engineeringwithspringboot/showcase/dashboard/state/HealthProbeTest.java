package com.engineeringwithspringboot.showcase.dashboard.state;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import com.engineeringwithspringboot.showcase.dashboard.FakeShowcase;
import com.engineeringwithspringboot.showcase.dashboard.exec.Env;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class HealthProbeTest {

    @Test
    void k3dHealthAsksTheLoadBalancerWithTheAppsHostName() throws Exception {
        var host = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/system/health", exchange -> {
            host.set(exchange.getRequestHeaders().getFirst("Host"));
            var body = "{\"status\":\"UP\",\"services\":{}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var base = "http://127.0.0.1:" + server.getAddress().getPort();
            var p = FakeShowcase.create().properties();
            var probe = new HealthProbe(new DashboardProperties(p.root(), p.pathPrepend(), p.kubeContext(), base, base,
                    p.healthPath(), p.outputCap(), p.history(), p.stateCache(), p.statsInterval(), p.killGrace(),
                    p.timeouts()));

            assertThat(probe.check("webhooks", Env.K3D).status()).isEqualTo("UP");
            assertThat(host.get()).isEqualTo("webhooks.localhost");
            assertThat(probe.check("webhooks", Env.LOCAL).status()).isEqualTo("UP");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void nothingListeningIsUnreachable() {
        var probe = new HealthProbe(FakeShowcase.create().properties());
        assertThat(probe.check("webhooks", Env.LOCAL).status()).isEqualTo("UNREACHABLE");
    }
}
