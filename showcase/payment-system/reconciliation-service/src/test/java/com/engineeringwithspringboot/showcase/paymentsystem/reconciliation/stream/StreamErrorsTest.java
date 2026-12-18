package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.stream;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.FixedBackOff;

class StreamErrorsTest {

    @Test
    void aDatabaseThatIsDownOrSlowIsWaitedForHoweverLongItTakes() {
        assertThat(attempts(new CannotCreateTransactionException("no connection"))).isEqualTo(FixedBackOff.UNLIMITED_ATTEMPTS);
        assertThat(attempts(new RuntimeException(new QueryTimeoutException("slow", new SQLException("", "57014")))))
                .isEqualTo(FixedBackOff.UNLIMITED_ATTEMPTS);
    }

    @Test
    void anythingElseGetsAFewTriesOnly() {
        assertThat(StreamErrors.backOff(new DataIntegrityViolationException("", new SQLException("", "23514")))).isNull();
        assertThat(StreamErrors.backOff(new IllegalStateException())).isNull();
    }

    private static long attempts(Throwable error) {
        return ((FixedBackOff) StreamErrors.backOff(error)).getMaxAttempts();
    }
}
