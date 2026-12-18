package com.engineeringwithspringboot.showcase.digitalwallet.wallet.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.ApiTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RetentionTest extends ApiTest {

    @Autowired
    private Retention retention;

    @Test
    void onlyWhatHasServedItsPurposeIsDeleted() {
        db.sql("""
                INSERT INTO outbox (message_key, payload, created_at, sent_at)
                SELECT 'retention', '{}', now() - interval '8 days', now() - interval '8 days' FROM generate_series(1, 2500)""").update();
        db.sql("""
                INSERT INTO outbox (message_key, payload, created_at, sent_at)
                VALUES ('retention', '{"keep": "sent lately"}', now(), now() - interval '6 days'),
                       ('retention', '{"keep": "never sent"}', now() - interval '99 days', NULL)""").update();
        db.sql("""
                INSERT INTO ledger_checks (started_at, finished_at, adds_up, result)
                SELECT now() - interval '91 days', now() - interval '91 days', true, '{"retention": true}' FROM generate_series(1, 2)""").update();

        retention.run();

        assertThat(db.sql("SELECT payload::jsonb ->> 'keep' FROM outbox WHERE message_key = 'retention' ORDER BY id")
                .query(String.class).list()).containsExactly("sent lately", "never sent");
        assertThat(db.sql("SELECT count(*) FROM ledger_checks WHERE result ->> 'retention' = 'true'").query(Long.class).single())
                .as("the last one is kept, however old").isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM ledger_checks").query(Long.class).single()).isPositive();

        db.sql("DELETE FROM ledger_checks WHERE result ->> 'retention' = 'true'").update();
        db.sql("DELETE FROM outbox WHERE message_key = 'retention'").update();
    }
}
