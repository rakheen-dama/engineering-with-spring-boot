package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsApplication;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Api;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Postgres;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** payment-service started as its own main does, so a test can stop it and start it again. */
final class Service implements AutoCloseable {

    private final ConfigurableApplicationContext context;
    final Api api;

    private Service(ConfigurableApplicationContext context) {
        this.context = context;
        this.api = new Api(port("local.server.port"));
    }

    static Service start(String databaseUrl, String connectUrl, String vaultUrl, String... more) {
        var args = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--TRACING_SAMPLING=0", "--LOG_FORMAT=",
                "--PAYMENTS_DB_URL=" + databaseUrl, "--PAYMENTS_DB_PASSWORD=" + Postgres.PASSWORD, "--PAYMENTS_DB_POOL=5",
                "--CONNECT_URL=" + connectUrl, "--VAULT_URL=" + vaultUrl,
                "--PAYMENTS_SECRETS_KEY=0123456789abcdef0123456789abcdef",
                "--GATEWAY_TO_PAYMENTS_TOKEN=" + Api.GATEWAY, "--RECONCILIATION_TO_PAYMENTS_TOKEN=" + Api.RECONCILIATION,
                "--PAYMENTS_TO_VAULT_TOKEN=test-token-payments_to_vault_token", "--payments.change-stream.check-interval=200ms",
                "--PAYMENTS_SEED_DEMO_MERCHANTS=true", "--SHOP_SECRET_KEY=0123456789abcdef"));
        args.addAll(List.of(more));
        return new Service(new SpringApplicationBuilder(PaymentsApplication.class)
                .properties("spring.config.name=" + PaymentsApplication.CONFIG_NAME).run(args.toArray(String[]::new)));
    }

    /** The probe's HTTP status. */
    int probe(String name) throws Exception {
        var uri = URI.create("http://127.0.0.1:" + port("local.management.port") + "/actuator/health/" + name);
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.discarding())
                .statusCode();
    }

    boolean ready() throws Exception {
        return probe("readiness") == 200;
    }

    Api.Reply changeStream() {
        return api.get("/dashboard/change-stream", null);
    }

    private int port(String property) {
        return context.getEnvironment().getRequiredProperty(property, Integer.class);
    }

    @Override
    public void close() {
        context.close();
    }
}
