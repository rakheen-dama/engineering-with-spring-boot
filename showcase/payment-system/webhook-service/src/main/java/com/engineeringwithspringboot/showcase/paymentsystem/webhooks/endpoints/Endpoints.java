package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.endpoints;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress.UrlRules;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.NotFound;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.Refused;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Merchants' webhook endpoints. Every query names the merchant: another one's endpoint is as good as none. */
@Component
public class Endpoints {

    public record Endpoint(String id, String url, Instant createdAt) {

        @JsonProperty
        String object() {
            return "webhook_endpoint";
        }
    }

    /** The only time the secret is shown. */
    public record Created(String id, String url, Instant createdAt, String secret) {

        @JsonProperty
        String object() {
            return "webhook_endpoint";
        }

        @Override
        public String toString() {
            return "Created[id=" + id + "]";
        }
    }

    static final String DELETED = "endpoint deleted";

    private static final Logger log = LoggerFactory.getLogger(Endpoints.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final UrlRules urls;
    private final SecretBox secrets;
    private final int limit;

    Endpoints(JdbcClient jdbc, TransactionTemplate transaction, UrlRules urls, SecretBox secrets,
              WebhooksProperties properties) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.urls = urls;
        this.secrets = secrets;
        this.limit = properties.maxEndpoints();
    }

    /** The URL's host is looked up first, with no database connection held. */
    public Created register(String merchantId, String url) {
        urls.check(url);
        var created = transaction.execute(tx -> insert(merchantId, url));
        log.info("endpoint {} registered for merchant {}", created.id(), merchantId);
        return created;
    }

    private Created insert(String merchantId, String url) {
        // One registration per merchant at a time: the repeat and the limit are judged on what the others committed.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:merchant, 0))").param("merchant", merchantId)
                .query((rs, n) -> true).single();
        var existing = jdbc.sql("SELECT id, url FROM endpoints WHERE merchant_id = :merchant AND deleted_at IS NULL")
                .param("merchant", merchantId).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list();
        existing.stream().filter(e -> e[1].equals(url)).findFirst().ifPresent(same -> {
            throw new Refused(Refused.Code.WEBHOOK_ENDPOINT_EXISTS,
                    "this URL is registered already; delete that endpoint to get a new secret")
                    .with("endpointId", same[0]);
        });
        if (existing.size() >= limit) {
            throw new Refused(Refused.Code.WEBHOOK_ENDPOINT_LIMIT, "a merchant can have at most " + limit + " endpoints");
        }
        var id = "we_" + hex(12);
        var secret = "whsec_" + hex(24);
        var sealed = secrets.seal(secret, id);
        var createdAt = jdbc.sql("""
                INSERT INTO endpoints (id, merchant_id, url, secret_ciphertext, secret_nonce)
                VALUES (:id, :merchant, :url, :ciphertext, :nonce) RETURNING created_at""")
                .param("id", id).param("merchant", merchantId).param("url", url)
                .param("ciphertext", sealed.ciphertext()).param("nonce", sealed.nonce())
                .query((rs, n) -> rs.getTimestamp(1).toInstant()).single();
        return new Created(id, url, createdAt, secret);
    }

    public List<Endpoint> list(String merchantId) {
        return jdbc.sql("""
                SELECT id, url, created_at FROM endpoints WHERE merchant_id = :merchant AND deleted_at IS NULL
                ORDER BY created_at DESC, id""")
                .param("merchant", merchantId)
                .query((rs, n) -> new Endpoint(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant())).list();
    }

    /**
     * Stops sending. The endpoint's row lock comes first: a fan-out in progress holds it shared until it commits, so
     * its deliveries are ended here too and none is left pending for an endpoint that is gone.
     */
    public void delete(String merchantId, String id) {
        transaction.executeWithoutResult(tx -> {
            int deleted = jdbc.sql("""
                    UPDATE endpoints SET deleted_at = now(), secret_ciphertext = NULL, secret_nonce = NULL
                    WHERE id = :id AND merchant_id = :merchant AND deleted_at IS NULL""")
                    .param("id", id).param("merchant", merchantId).update();
            if (deleted == 0) {
                throw new NotFound("no such webhook endpoint");
            }
            jdbc.sql("""
                    UPDATE deliveries SET status = 'failed', last_error = :reason, finished_at = now(), lease_until = NULL
                    WHERE endpoint_id = :id AND status = 'pending'""").param("reason", DELETED).param("id", id).update();
        });
        log.info("endpoint {} of merchant {} deleted", id, merchantId);
    }

    private static String hex(int bytes) {
        var random = new byte[bytes];
        RANDOM.nextBytes(random);
        return HexFormat.of().formatHex(random);
    }
}
