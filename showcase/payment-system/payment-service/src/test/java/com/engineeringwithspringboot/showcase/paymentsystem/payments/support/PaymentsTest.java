package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.merchants.Merchants;
import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The service against a real Postgres and a stand-in vault, without the change stream. One context for every subclass;
 * each test has a merchant of its own. Sweeps happen only when a test asks.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=payment-service", "management.server.port=0", "TRACING_SAMPLING=0", "LOG_FORMAT=",
        "PAYMENTS_DB_PASSWORD=" + Postgres.PASSWORD, "PAYMENTS_DB_POOL=" + PaymentsTest.POOL,
        "PAYMENTS_SECRETS_KEY=0123456789abcdef0123456789abcdef",
        "GATEWAY_TO_PAYMENTS_TOKEN=" + Api.GATEWAY, "RECONCILIATION_TO_PAYMENTS_TOKEN=" + Api.RECONCILIATION,
        "PAYMENTS_TO_VAULT_TOKEN=test-token-payments_to_vault_token", "payments.vault.timeout=3s",
        "PAYMENTS_CREATE_TOPICS=false", "PAYMENTS_REGISTER_CONNECTOR=false", "PAYMENTS_SWEEP_INTERVAL=1h",
        "PAYMENTS_SEED_DEMO_MERCHANTS=true", "SHOP_SECRET_KEY=" + PaymentsTest.SHOP_SECRET})
public abstract class PaymentsTest {

    public static final int POOL = 5;
    protected static final String SHOP_SECRET = "0123456789abcdef-the-shops";
    protected static final VaultStub vault = new VaultStub();

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected HikariDataSource dataSource;

    @Autowired
    protected Merchants merchants;

    protected Api api;
    protected String merchant;
    protected ExecutorService threads;

    @DynamicPropertySource
    static void infra(DynamicPropertyRegistry registry) {
        registry.add("PAYMENTS_DB_URL", () -> Postgres.url("payments"));
        registry.add("VAULT_URL", vault::url);
    }

    /** Writes down every change of the two tables, one row per statement's row, as the change stream will see them. */
    @BeforeEach
    void setUp() {
        jdbc.sql("""
                CREATE TABLE IF NOT EXISTS test_changes (
                    seq bigint GENERATED ALWAYS AS IDENTITY, payment text, entity text, status text)""").update();
        jdbc.sql("""
                CREATE OR REPLACE FUNCTION test_note_change() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    INSERT INTO test_changes (payment, entity, status) VALUES (
                        to_jsonb(NEW) ->> (CASE TG_TABLE_NAME WHEN 'transactions' THEN 'payment_intent_id' ELSE 'id' END),
                        CASE TG_TABLE_NAME WHEN 'transactions' THEN 'attempt' ELSE 'payment' END, NEW.status);
                    RETURN NULL;
                END $$""").update();
        for (var table : List.of("payment_intents", "transactions")) {
            jdbc.sql("CREATE OR REPLACE TRIGGER test_changes AFTER INSERT OR UPDATE ON " + table
                    + " FOR EACH ROW EXECUTE FUNCTION test_note_change()").update();
        }
        api = new Api(port);
        merchant = merchants.onboard("Test shop").id();
        threads = Executors.newVirtualThreadPerTaskExecutor();
    }

    @AfterEach
    void stopThreads() {
        threads.close();
    }

    /** {@code "payment processing"}, {@code "attempt pending"}, ... in the order they were written. */
    protected List<String> changes(String payment) {
        return jdbc.sql("SELECT entity || ' ' || status FROM test_changes WHERE payment = :payment ORDER BY seq")
                .param("payment", payment).query(String.class).list();
    }

    protected String column(String table, String id, String column) {
        return jdbc.sql("SELECT " + column + "::text FROM " + table + " WHERE id = :id").param("id", id)
                .query((row, n) -> new String[] {row.getString(1)}).single()[0];
    }

    protected String paymentStatus(String payment) {
        return column("payment_intents", payment, "status");
    }

    protected int attempts(String payment) {
        return jdbc.sql("SELECT count(*) FROM transactions WHERE payment_intent_id = :id").param("id", payment)
                .query(Integer.class).single();
    }

    protected String onlyAttempt(String payment) {
        return jdbc.sql("SELECT id FROM transactions WHERE payment_intent_id = :id").param("id", payment)
                .query(String.class).single();
    }
}
