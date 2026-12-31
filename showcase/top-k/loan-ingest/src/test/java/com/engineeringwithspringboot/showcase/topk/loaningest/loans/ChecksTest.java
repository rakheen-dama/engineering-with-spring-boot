package com.engineeringwithspringboot.showcase.topk.loaningest.loans;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties;
import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties.Passes;
import com.engineeringwithspringboot.showcase.topk.loaningest.kafka.LoanEvent;
import com.engineeringwithspringboot.showcase.topk.loaningest.loans.Loans.Loan;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Contract;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.InvalidInput;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.InvalidInput.Problem;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/handing-in.json, case by case (gaps 1 and 7: how old a loan may be). */
class ChecksTest {

    private static final JsonNode VECTORS = Contract.vectors("handing-in");
    private static final Instant NOW = Instant.parse("2026-12-30T14:00:00Z");
    private static final String LATELY = "2026-12-30T13:00:00Z";

    private final Checks checks = new Checks(properties());

    static IngestProperties properties() {
        return new IngestProperties(0, 16, Duration.ofSeconds(2), Duration.ofSeconds(1), null, 500, Duration.ofDays(7), Duration.ofMinutes(1),
                new Passes("test-key-0123456789abcdef0123456789abcdef", Set.of()));
    }

    @TestFactory
    Stream<DynamicTest> times() {
        return VECTORS.required("times").valueStream().map(one -> DynamicTest.dynamicTest(one.required("name").asString(), () -> {
            var receivedAt = Instant.parse(one.required("receivedAt").asString());
            var loans = List.of(new Loan("hw-0001", one.required("loanedAt").asString()));
            switch (one.required("answer").asInt()) {
                case 202 -> assertThat(checks.check("k", loans, receivedAt)).containsExactly(new LoanEvent("hw-0001",
                        one.required("kept").asString(), one.required("receivedAt").asString()));
                case 422 -> assertThat(refusal(loans, receivedAt).code().key()).isEqualTo(one.required("code").asString());
                default -> assertThat(problems("k", loans)).extracting(Problem::field).containsExactly("loans[0].loanedAt");
            }
        }));
    }

    @TestFactory
    Stream<DynamicTest> mixed() {
        return VECTORS.required("mixed").valueStream().map(one -> DynamicTest.dynamicTest(one.required("code").asString(), () -> {
            var loans = one.required("loanedAt").valueStream().map(time -> new Loan("hw-0001", time.asString())).toList();
            var refused = refusal(loans, Instant.parse(one.required("receivedAt").asString()));
            assertThat(refused.code().key()).isEqualTo(one.required("code").asString());
            assertThat(refused.properties().get("refused")).isEqualTo(one.required("refused").valueStream().map(JsonNode::asInt).toList());
        }));
    }

    @TestFactory
    Stream<DynamicTest> titleIds() {
        return VECTORS.required("titleIds").valueStream().map(one -> DynamicTest.dynamicTest(one.toString(), () -> {
            var loans = List.of(new Loan(one.required("titleId").asString(), LATELY));
            if (one.required("taken").asBoolean()) {
                assertThat(checks.check("k", loans, NOW)).hasSize(1);
            } else {
                assertThat(problems("k", loans)).extracting(Problem::field).containsExactly("loans[0].titleId");
            }
        }));
    }

    @TestFactory
    Stream<DynamicTest> requestKeys() {
        return VECTORS.required("requestKeys").valueStream().map(one -> DynamicTest.dynamicTest(one.required("requestKey").asString(), () -> {
            var loans = one.required("loans").valueStream()
                    .map(loan -> new Loan(loan.required("titleId").asString(), loan.required("loanedAt").asString())).toList();
            assertThat(RequestKey.of(one.required("deskId").asString(), one.required("idempotencyKey").asString(), loans))
                    .isEqualTo(one.required("requestKey").asString());
        }));
    }

    /** By this service's clock, cut like the other time. */
    @Test
    void theClockIsCutBeforeItIsCompared() {
        var event = checks.check("k", List.of(new Loan("a", "2026-12-23T14:00:00.123Z")), NOW.plusNanos(123_999_999)).getFirst();
        assertThat(event.receivedAt()).isEqualTo("2026-12-30T14:00:00.123Z");
    }

    @Test
    void timesThatOnlyLookLikeTimes() {
        for (var time : new String[] {"2026-12-30T13:00:60Z", "2026-12-30T13:00:00+18:01", "2026-12-30T13:00:00+99:99", "2026-12-30T13:00:00.1234567891Z",
                "2026-12-30t13:00:00z", "2026-12-30T13:00:00Z\n", " 2026-12-30T13:00:00Z", "٢٠٢٦-12-30T13:00:00Z", "", null}) {
            assertThat(problems("k", List.of(new Loan("a", time)))).as("%s", time).extracting(Problem::field).containsExactly("loans[0].loanedAt");
        }
    }

    @Test
    void howMany() {
        var one = new Loan("a", LATELY);
        assertThat(checks.check("k", Collections.nCopies(500, one), NOW)).hasSize(500);
        for (var loans : Arrays.asList(null, List.<Loan>of(), Collections.nCopies(501, one))) {
            assertThat(problems("k", loans)).extracting(Problem::field).containsExactly("loans");
        }
    }

    @Test
    void theKey() {
        var loans = List.of(new Loan("a", LATELY));
        assertThat(checks.check("aZ09_.:-".repeat(8), loans, NOW)).hasSize(1);
        for (var key : new String[] {null, "", "a b", "a,b", "é", "k\n", "x".repeat(65)}) {
            assertThat(problems(key, loans)).as("%s", key).extracting(Problem::field).containsExactly("Idempotency-Key");
        }
    }

    /** Not one problem at a time, and never an answer that is larger than what was sent. */
    @Test
    void manyProblemsAtOnce() {
        assertThat(problems(null, Arrays.asList(new Loan(null, null), null))).extracting(Problem::field)
                .containsExactly("Idempotency-Key", "loans[0].titleId", "loans[0].loanedAt", "loans[1]");
        assertThat(problems("k", new ArrayList<>(Collections.nCopies(500, new Loan(null, null))))).hasSize(20);
    }

    private List<Problem> problems(String key, List<Loan> loans) {
        var thrown = catchThrowable(() -> checks.check(key, loans, NOW));
        assertThat(thrown).isInstanceOf(InvalidInput.class);
        return ((InvalidInput) thrown).problems();
    }

    private Refused refusal(List<Loan> loans, Instant receivedAt) {
        var thrown = catchThrowable(() -> checks.check("k", loans, receivedAt));
        assertThat(thrown).isInstanceOf(Refused.class);
        return (Refused) thrown;
    }
}
