package com.engineeringwithspringboot.showcase.topk.desks.books;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The body of a request, to the byte: contracts/openapi/handing-in.yaml. */
class SealedTest {

    @Test
    void readsLikeThis() {
        var loans = List.of(new Loan("hw-0001", Instant.parse("2026-12-30T13:58:20Z")), new Loan("A.b_c:d-1", Instant.parse("2026-12-30T13:58:20.120Z")));

        assertThat(new Sealed(1, "desk-01", UUID.randomUUID(), loans, false).body()).asString(UTF_8).isEqualTo("{\"loans\":["
                + "{\"titleId\":\"hw-0001\",\"loanedAt\":\"2026-12-30T13:58:20.000Z\"},"
                + "{\"titleId\":\"A.b_c:d-1\",\"loanedAt\":\"2026-12-30T13:58:20.120Z\"}]}");
    }

    @Test
    void theLargestFits() {
        var loan = new Loan("x".repeat(64), Instant.EPOCH);
        assertThat(new Sealed(1, "desk-01", UUID.randomUUID(), Collections.nCopies(Sealed.MOST, loan), false).body().length).isLessThan(65_536);
    }
}
