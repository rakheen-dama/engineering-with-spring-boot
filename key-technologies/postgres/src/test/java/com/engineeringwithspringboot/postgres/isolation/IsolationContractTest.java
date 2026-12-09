package com.engineeringwithspringboot.postgres.isolation;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What the transaction saw, and (for write skew) the database state afterwards and Postgres's SQLSTATE. */
@PostgresIntegrationTest
public abstract class IsolationContractTest {

    @Autowired Map<String, Isolation> strategies;
    @Autowired Anomalies anomalies;

    protected abstract String strategy();

    int level() {
        return strategies.get(strategy()).level();
    }

    @Test
    void readingARowTwiceGivesTheSameValue() throws Exception {
        var reads = anomalies.nonRepeatableRead(level());

        assertThat(reads.second()).as("second read of the balance (first: %d)", reads.first()).isEqualTo(reads.first());
    }

    @Test
    void countingTwiceGivesTheSameCount() throws Exception {
        var reads = anomalies.phantomRead(level());

        assertThat(reads.second()).as("second count (first: %d)", reads.first()).isEqualTo(reads.first());
    }

    @Test
    void someoneStaysOnCall() throws Exception {
        var outcome = anomalies.writeSkew(level());

        assertThat(outcome.onCallAfter()).as("doctors on call afterwards; session B's error: %s", outcome.sessionBError())
                .isGreaterThanOrEqualTo(1);
    }
}
