package com.engineeringwithspringboot.postgres.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Episode 2b: a partial index holds only the rows it covers. */
@PostgresIntegrationTest
class PartialIndexSizeTest {

    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;

    @Test
    void isAFractionOfAFullIndex() {
        // DDL is transactional in Postgres: build both indexes fresh, measure them, roll them back.
        long[] sizes = tx.execute(status -> {
            jdbc.sql("CREATE INDEX members_email_partial ON members (email) WHERE status = 'active'").update();
            jdbc.sql("CREATE INDEX members_email_full ON members (email)").update();
            status.setRollbackOnly();
            return new long[] {size("members_email_partial"), size("members_email_full")};
        });
        long partial = sizes[0];
        long full = sizes[1];

        assertThat(partial).as("partial %d bytes vs full %d bytes (20%% of members are active)", partial, full)
                .isLessThan(full / 3);
    }

    private long size(String index) {
        return jdbc.sql("SELECT pg_relation_size(?::regclass)").param(index).query(Long.class).single();
    }
}
