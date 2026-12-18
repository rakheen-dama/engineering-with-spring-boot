package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Api.Reply;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the tests over HTTP share. After each of them the books add up. */
public abstract class ApiTest extends WalletTest {

    /** @param account what nobody outside the service but funding-service ever sees */
    public record Somebody(String userId, String handle, String name, String account) {
    }

    @LocalServerPort
    private int port;

    @Autowired
    protected JdbcClient db;

    @Autowired
    private HikariDataSource pool;

    protected Api api;

    @BeforeEach
    void api() {
        api = new Api(port);
    }

    @AfterEach
    void theBooksAddUpAndEveryConnectionIsBack() {
        Books.addUp(db);
        await("connections that a request took and never gave back").atMost(Duration.ofSeconds(5))
                .until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
    }

    protected Somebody person(String name) {
        return open(name, "person");
    }

    protected Somebody person(String name, long amount) {
        var person = person(name);
        topUp(person, amount);
        return person;
    }

    protected Somebody shop(String name) {
        return open(name, "shop");
    }

    private Somebody open(String name, String kind) {
        var opened = api.post("/api/people", null, null,
                "{\"handle\":\"%s\",\"name\":\"%s\",\"kind\":\"%s\"}".formatted(handle("t"), name, kind));
        assertThat(opened.status()).as(opened.text()).isEqualTo(201);
        return new Somebody(opened.get("/userId"), opened.get("/handle"), name,
                api.internal("/internal/accounts/" + opened.get("/userId")).get("/accountId"));
    }

    protected static String handle(String beginning) {
        return beginning + "-" + UUID.randomUUID().toString().substring(0, 18);
    }

    protected static String key() {
        return UUID.randomUUID().toString();
    }

    protected static String reference(String prefix) {
        return Ids.next(prefix);
    }

    protected String topUp(Somebody person, long amount) {
        var reference = reference("tu_");
        assertThat(step("top_up", person, amount, reference).status()).isEqualTo(201);
        return reference;
    }

    /** As funding-service asks, with the key the contract gives the step. */
    protected Reply step(String kind, Somebody person, long amount, String reference) {
        return step(kind, person.account(), amount, reference, kind.replace('_', '-') + ":" + reference);
    }

    protected Reply step(String kind, String account, long amount, String reference, String key) {
        return api.internal("/internal/postings", key,
                "{\"kind\":\"%s\",\"accountId\":\"%s\",\"amount\":%d,\"reference\":\"%s\"}".formatted(kind, account, amount, reference));
    }

    protected Reply pay(Somebody from, Somebody to, long amount) {
        return pay(from, to, amount, key());
    }

    protected Reply pay(Somebody from, Somebody to, long amount, String key) {
        return api.post("/api/transfers", from.userId(), key, "{\"to\":\"%s\",\"amount\":%d}".formatted(to.handle(), amount));
    }

    protected long balance(Somebody person) {
        return api.get("/api/wallet", person.userId()).number("/balance");
    }

    protected long onHold(Somebody person) {
        return api.get("/api/wallet", person.userId()).number("/onHold");
    }

    protected static void assertRefused(Reply reply, int status, String code) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(status);
        assertThat(reply.get("/code")).isEqualTo(code);
    }
}
