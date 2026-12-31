package com.engineeringwithspringboot.showcase.topk.loancounter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Who may open which database, as postgres/init.sh sets it up. */
class DatabaseRightsTest {

    @ParameterizedTest
    @ValueSource(strings = {"loans_0", "loans_1", "loans_2", "loans_3"})
    void counterMakesHypertablesOnItsShards(String shard) throws SQLException {
        try (var connection = Postgres.as("counter", Postgres.PASSWORD, shard); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);                // and is closed without a commit
            statement.execute("""
                    CREATE TABLE proof (minute timestamptz NOT NULL) WITH (tsdb.hypertable, tsdb.partition_column = 'minute',
                        tsdb.enable_columnstore = false)""");
            try (var rows = statement.executeQuery("SELECT hypertable_name FROM timescaledb_information.hypertables")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("proof");
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"counter, desks", "counter, postgres", "counter, template1", "desks, loans_0", "desks, loans_1", "desks, loans_2",
            "desks, loans_3", "desks, postgres", "desks, template1"})
    void nobodyOpensWhatIsNotTheirs(String user, String database) {
        assertThatThrownBy(() -> Postgres.as(user, Postgres.PASSWORD, database).close())
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("42501"));
    }

    @Test
    void aPasswordIsNeeded() {
        assertThatThrownBy(() -> Postgres.as("counter", "another-password", "loans_0").close())
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("28P01"));
    }
}
