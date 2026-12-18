package com.engineeringwithspringboot.showcase.paymentsystem.shop.webhooks;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.ShopProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell.Copperbell;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * This shop's webhook endpoint at Copperbell. Registered in the background, again and again until it works: the shop
 * serves whether Copperbell is up or not. The secret is shown once and kept in the database. If the endpoint exists there
 * and its secret isn't here (lost with the answer, or with our database), it is deleted and registered again.
 */
@Component
public class Endpoint {

    private record Registered(String id, String url, String secret) {
    }

    private static final Logger log = LoggerFactory.getLogger(Endpoint.class);
    private static final String PATH = "/v1/webhook-endpoints";

    private final JdbcClient jdbc;
    private final Copperbell copperbell;
    private final String url;
    private final JsonMapper json;
    private boolean done;                                       // touched by the one scheduled run at a time

    Endpoint(JdbcClient jdbc, Copperbell copperbell, ShopProperties properties, JsonMapper json) {
        this.jdbc = jdbc;
        this.copperbell = copperbell;
        this.url = properties.webhookUrl().toString();
        this.json = json;
    }

    public Optional<String> id() {
        return stored().map(Registered::id);
    }

    Optional<String> secret() {
        return stored().map(Registered::secret);
    }

    private Optional<Registered> stored() {
        return jdbc.sql("SELECT id, url, secret FROM webhook_endpoint WHERE url = ?").param(url).query(Registered.class)
                .optional();
    }

    @Scheduled(fixedDelayString = "${shop.registration-retry}")
    void register() {
        if (!done) {
            done = stored().map(this::stillThere).orElseGet(this::create);
        }
    }

    /** Asked once per start: an endpoint deleted over there (on the dashboard, say) would never be called again. */
    private boolean stillThere(Registered endpoint) {
        var answer = copperbell.get(PATH).filter(a -> a.status() == 200);
        if (answer.isEmpty()) {
            return false;                                       // can't tell: ask again, and keep the endpoint we have
        }
        for (var item : answer.get().body().path("items")) {
            if (endpoint.id().equals(item.path("id").asString())) {
                return true;
            }
        }
        return create();
    }

    private boolean create() {
        var answer = copperbell.post(PATH, null, json.writeValueAsBytes(Map.of("url", url))).orElse(null);
        if (answer == null) {
            return false;
        }
        if (answer.status() == 201) {
            jdbc.sql("""
                    INSERT INTO webhook_endpoint (id, url, secret) VALUES (?, ?, ?)
                    ON CONFLICT (only_one) DO UPDATE SET id = excluded.id, url = excluded.url, secret = excluded.secret""")
                    .params(answer.text("id"), url, answer.text("secret")).update();
            log.info("webhook endpoint {} registered", answer.text("id"));
            return true;
        }
        if ("webhook-endpoint-exists".equals(answer.text("code"))) {
            copperbell.delete(PATH + "/" + answer.text("endpointId"));
            return false;                                       // registered by the next run
        }
        log.warn("webhook endpoint not registered: {} {}", answer.status(), answer.text("code"));
        return false;
    }
}
