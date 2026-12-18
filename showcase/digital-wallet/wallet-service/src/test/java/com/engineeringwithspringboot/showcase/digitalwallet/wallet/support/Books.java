package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.jdbc.core.simple.JdbcClient;

/** What is true of the ledger after every test, whatever it did. Not the product's own check: that one is tested against it. */
public final class Books {

    private Books() {
    }

    public static void addUp(JdbcClient db) {
        assertThat(db.sql("""
                SELECT m.id FROM movements m LEFT JOIN entries e ON e.movement_id = m.id
                GROUP BY m.id HAVING count(e.amount) < 2 OR sum(e.amount) <> 0""").query(String.class).list())
                .as("movements whose entries don't cancel out").isEmpty();
        assertThat(db.sql("""
                SELECT b.account_id FROM balances b
                LEFT JOIN (SELECT account_id, part, sum(amount) AS total FROM entries GROUP BY 1, 2) e
                       ON e.account_id = b.account_id AND e.part = b.part
                WHERE b.amount <> coalesce(e.total, 0)""").query(String.class).list())
                .as("balances that aren't the sum of their entries").isEmpty();
        assertThat(db.sql("SELECT sum(amount) FROM balances").query(Long.class).single()).as("all money").isZero();
        assertThat(db.sql("""
                SELECT count(*) FROM movements m LEFT JOIN outbox o ON o.payload::jsonb ->> 'movementId' = m.id
                WHERE o.id IS NULL""").query(Long.class).single())
                .as("movements nobody would hear of").isZero();
    }
}
