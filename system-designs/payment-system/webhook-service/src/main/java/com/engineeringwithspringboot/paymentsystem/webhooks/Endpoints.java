package com.engineeringwithspringboot.paymentsystem.webhooks;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Merchants' webhook endpoints, through the gateway. The secret is returned on registration, never in a listing. */
@RestController
class Endpoints {

    record Endpoint(String id, String merchantId, String url, String secret) {
    }

    record NewEndpoint(String url) {
    }

    record Created(String id, String object, String url, String secret) {
    }

    record Listed(String id, String url, Instant createdAt) {
    }

    private final JdbcClient jdbc;
    private final Egress egress;
    private final SecureRandom random = new SecureRandom();

    Endpoints(JdbcClient jdbc, Egress egress) {
        this.jdbc = jdbc;
        this.egress = egress;
    }

    /**
     * Registers an endpoint: 201 with its secret. The same URL again returns the existing endpoint and its secret
     * (200): the caller holds the merchant's secret key, so it may see its own signing secret (Stripe's dashboard
     * reveals it too), and a restarted server can register on every start without collecting duplicates.
     */
    @PostMapping("/v1/webhook-endpoints")
    ResponseEntity<Created> create(@RequestHeader("X-Merchant-Id") String merchantId, @RequestBody NewEndpoint request) {
        egress.check(request.url());
        var id = new byte[12];
        var secret = new byte[24];
        random.nextBytes(id);
        random.nextBytes(secret);                 // drawn apart from the id: the id is shown, the secret isn't
        int created = jdbc.sql("""
                INSERT INTO endpoints (id, merchant_id, url, secret) VALUES (?, ?, ?, ?)
                ON CONFLICT (merchant_id, url) DO NOTHING""")
                .params("we_" + HexFormat.of().formatHex(id), merchantId, request.url(),
                        "whsec_" + HexFormat.of().formatHex(secret))
                .update();
        var endpoint = jdbc.sql("SELECT id, merchant_id, url, secret FROM endpoints WHERE merchant_id = ? AND url = ?")
                .params(merchantId, request.url()).query(Endpoint.class).single();
        return ResponseEntity.status(created == 1 ? HttpStatus.CREATED : HttpStatus.OK)
                .body(new Created(endpoint.id(), "webhook_endpoint", endpoint.url(), endpoint.secret()));
    }

    @GetMapping("/v1/webhook-endpoints")
    List<Listed> list(@RequestHeader("X-Merchant-Id") String merchantId) {
        return jdbc.sql("SELECT id, url, created_at FROM endpoints WHERE merchant_id = ? ORDER BY created_at")
                .param(merchantId).query(Listed.class).list();
    }

    List<Endpoint> forMerchant(String merchantId) {
        return jdbc.sql("SELECT id, merchant_id, url, secret FROM endpoints WHERE merchant_id = ?").param(merchantId)
                .query(Endpoint.class).list();
    }

    @ExceptionHandler(Egress.Refused.class)
    ResponseEntity<Map<String, Object>> refused(Egress.Refused e) {
        return ResponseEntity.badRequest().body(Map.of("error",
                Map.of("type", "invalid_request", "message", "endpoint refused: " + e.getMessage())));
    }
}
