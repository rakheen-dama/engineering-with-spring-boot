package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The service as it runs, with its own database, between a fake wallet and a fake network. The clock would ask first after
 * 30 s, which no test waits for: a round starts because an event came, or because the test made the row {@link #due}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=funding-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "FUNDING_DB_PASSWORD=" + Postgres.PASSWORD, "GATEWAY_TO_FUNDING_TOKEN=" + Api.GATEWAY,
        "FUNDING_TO_WALLET_TOKEN=test-token-funding-to-wallet", "FUNDING_TO_NETWORK_TOKEN=test-token-funding-to-network",
        "NETWORK_WEBHOOK_SECRET=" + Api.SECRET, "funding.settle.poll-interval=30ms", "FUNDING_BOOKS_INTERVAL=1d", "funding.books.first-after=1d",
        "funding.books.recheck-after=300ms", "funding.books.page=2"})
public abstract class FundingTest {

    protected static final FakeWallet WALLET = new FakeWallet();
    protected static final FakeNetwork NETWORK = new FakeNetwork();

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("FUNDING_DB_URL", () -> Postgres.url("funding"));
        registry.add("WALLET_URL", WALLET::url);
        registry.add("PAYMENT_NETWORK_URL", NETWORK::url);
    }

    @Autowired
    protected JdbcClient jdbc;
    @LocalServerPort
    int port;
    protected Api api;

    @BeforeEach
    void connect() {
        api = new Api(port);
    }

    /** Nothing of this test goes on in the next one. */
    @AfterEach
    void quieten() {
        WALLET.reset();
        NETWORK.reset();
        jdbc.sql("UPDATE top_ups SET next_check_at = NULL").update();
        jdbc.sql("UPDATE cash_outs SET next_check_at = NULL").update();
    }

    protected Person person(long balance) {
        return Person.with(balance, WALLET, jdbc);
    }

    protected static String table(String id) {
        return id.startsWith("tu_") ? "top_ups" : "cash_outs";
    }

    /** The clock has come round to it. */
    protected void due(String id) {
        assertThat(jdbc.sql("UPDATE " + table(id) + " SET next_check_at = now() WHERE id = ?").param(id).update()).isOne();
    }

    /** It is that old, and so is the last the network said about it. */
    protected void age(String id, String interval) {
        jdbc.sql("UPDATE " + table(id) + " SET created_at = created_at - cast(? AS interval),"
                        + " heard_at = heard_at - cast(? AS interval) WHERE id = ?").params(interval, interval, id).update();
        jdbc.sql("UPDATE steps SET at = at - cast(? AS interval) WHERE reference = ?").params(interval, id).update();
    }

    protected String status(String id) {
        return jdbc.sql("SELECT status FROM " + table(id) + " WHERE id = ?").param(id).query(String.class).single();
    }

    protected Object column(String id, String column) {
        return jdbc.sql("SELECT " + column + " FROM " + table(id) + " WHERE id = ?").param(id)
                .query((row, n) -> new Object[] {row.getObject(1)}).single()[0];
    }

    protected int questions(String id) {
        return (Integer) column(id, "questions");
    }

    protected void awaitStatus(String id, String status) {
        await().atMost(Duration.ofSeconds(8)).pollInterval(Duration.ofMillis(20))
                .untilAsserted(() -> assertThat(status(id)).isEqualTo(status));
    }

    /** Asked so often, and nothing left to ask. */
    protected void awaitRest(String id, int questions) {
        await().atMost(Duration.ofSeconds(8)).pollInterval(Duration.ofMillis(20)).untilAsserted(() -> {
            assertThat(questions(id)).isGreaterThanOrEqualTo(questions);
            assertThat(column(id, "next_check_at")).isNull();
        });
    }

    protected void awaitQuestions(String id, int questions) {
        await().atMost(Duration.ofSeconds(8)).pollInterval(Duration.ofMillis(20))
                .untilAsserted(() -> assertThat(questions(id)).isGreaterThanOrEqualTo(questions));
    }

    /** The one this person asked for, as soon as it is recorded. */
    protected String recorded(Person person, String table) {
        return await().atMost(Duration.ofSeconds(8)).pollInterval(Duration.ofMillis(10)).until(
                () -> jdbc.sql("SELECT id FROM " + table + " WHERE user_id = ?").param(person.userId())
                        .query(String.class).optional().orElse(null), java.util.Objects::nonNull);
    }

    protected long count(String sql, Object... parameters) {
        return jdbc.sql(sql).params(parameters).query(Long.class).single();
    }
}
