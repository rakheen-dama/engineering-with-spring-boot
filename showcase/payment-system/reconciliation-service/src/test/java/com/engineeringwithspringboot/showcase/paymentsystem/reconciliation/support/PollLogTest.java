package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.CannotCreateTransactionException;

@ExtendWith(OutputCaptureExtension.class)
class PollLogTest {

    private final PollLog inquiries = new PollLog(LoggerFactory.getLogger(PollLogTest.class), "inquiries");

    @Test
    void anOutageIsTwoLinesHoweverLongItLasts(CapturedOutput output) {
        inquiries.poll(() -> { });
        for (int i = 0; i < 20; i++) {
            inquiries.poll(() -> {
                throw new CannotCreateTransactionException("no connection");
            });
        }
        inquiries.poll(() -> { });
        inquiries.poll(() -> { });

        assertThat(output.getAll().lines().filter(line -> line.contains("inquiries: the database is unavailable"))).hasSize(1);
        assertThat(output.getAll().lines().filter(line -> line.contains("inquiries: the database is back"))).hasSize(1);
        assertThat(output.getAll()).doesNotContain("\tat ");
    }

    @Test
    void aBugIsNotAnOutage() {
        assertThatThrownBy(() -> inquiries.poll(() -> {
            throw new IllegalStateException("bug");
        })).hasMessage("bug");
    }
}
