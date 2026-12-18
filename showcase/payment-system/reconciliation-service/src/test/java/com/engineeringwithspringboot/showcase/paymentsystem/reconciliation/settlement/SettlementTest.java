package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.Changes.Charge;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.IntegrationTest;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.Outside.Line;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ReconciliationProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.trace.TraceContexts;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class SettlementTest extends IntegrationTest {

    private static LocalDate next = LocalDate.of(2026, 3, 1);

    @Autowired
    Runs runs;
    @Autowired
    SettlementRunner runner;

    /** Each test has three days of its own; this is the middle one. */
    LocalDate day;

    @BeforeEach
    void ownDays() {
        day = next.plusDays(1);
        next = next.plusDays(3);
    }

    /** ACCEPTANCE.md, J6, figure by figure. */
    @Test
    void aFileThatLeavesOneOutAndPaysLessForAnotherAndIsRepairedLater() {
        var eleven = known(charge(1100, at(day, "10:00:00")), "succeeded");
        var twelve = known(charge(1200, at(day, "10:00:01")), "succeeded");
        var thirteen = known(charge(1300, at(day, "10:00:02")), "succeeded");
        file(day, line(eleven), line(thirteen, 1250));

        var run = run(day);
        assertThat(run.path("state").asString()).isEqualTo("done");
        assertThat(run.path("startedBy").asString()).isEqualTo("operator");
        assertThat(counts(run)).isEqualTo("lines 2, matched 1, resolved 0, discrepancies 2");
        assertThat(discrepancies(eleven)).isEmpty();
        var missing = discrepancies(twelve).getFirst();
        assertThat(summary(missing)).isEqualTo("missing_at_network succeeded 1200 usd / null open null");
        var mismatch = discrepancies(thirteen).getFirst();
        assertThat(summary(mismatch)).isEqualTo("amount_mismatch succeeded 1300 usd / approved 1250 usd open null");
        assertThat(open(eleven)).isZero();
        assertThat(open(twelve)).isEqualTo(1200);
        assertThat(open(thirteen)).isEqualTo(50);
        assertTotalsAreZero();
        var journals = journals(eleven, twelve, thirteen);
        assertThat(journals).hasSize(5);

        run(day);
        assertThat(discrepancies(twelve)).singleElement().satisfies(d -> {
            assertThat(d.path("id")).isEqualTo(missing.path("id"));
            assertThat(d.path("firstSeenAt")).isEqualTo(missing.path("firstSeenAt"));
            assertThat(d.path("lastSeenAt").asString()).isGreaterThan(missing.path("lastSeenAt").asString());
        });
        assertThat(discrepancies(thirteen)).hasSize(1);
        assertThat(journals(eleven, twelve, thirteen)).isEqualTo(journals);

        file(day, line(eleven), line(twelve), line(thirteen, 1250));
        assertThat(counts(run(day))).isEqualTo("lines 3, matched 2, resolved 0, discrepancies 1");
        assertThat(discrepancies(twelve)).singleElement().satisfies(d -> assertThat(summary(d))
                .isEqualTo("missing_at_network succeeded 1200 usd / null closed found_in_a_later_file"));
        assertThat(open(twelve)).isZero();

        var review = "/operator/discrepancies/" + mismatch.path("id").asString() + "/review";
        var reviewed = asOperator(review, "{\"note\":\"asked the network\"}");
        assertThat(reviewed.status()).isEqualTo(200);
        assertThat(reviewed.body().path("review").path("note").asString()).isEqualTo("asked the network");
        assertThat(reviewed.body().path("review").path("by").asString()).isEqualTo("operator");
        assertThat(reviewed.body().path("state").asString()).isEqualTo("open");
        assertThat(open(thirteen)).as("reviewing moves no money").isEqualTo(50);
        assertThat(asOperator(review, "{\"note\":\"again\"}").code()).isEqualTo("discrepancy-reviewed");
        assertThat(asOperator("/operator/discrepancies/" + missing.path("id").asString() + "/review", "{\"note\":\"x\"}").code())
                .isEqualTo("discrepancy-closed");
        assertTotalsAreZero();

        file(day, line(eleven), line(twelve), line(thirteen));
        run(day);
        assertThat(summary(discrepancies(thirteen).getFirst()))
                .isEqualTo("amount_mismatch succeeded 1300 usd / approved 1250 usd closed agrees_now");
        assertThat(open(thirteen)).as("the ledger keeps what was paid first").isEqualTo(50);
    }

    /** Gap 1: too young for its own day's run, and outside the next day's. */
    @Test
    void aChargeLeftOpenInTheLastMinutesOfADayIsSettledByTheNextDaysRun() {
        var charge = known(charge(2000, at(day, "23:59:45")), "pending");
        run(day);
        assertThat(OUTSIDE.charges.get(charge.reference()).status()).as("younger than the margin").isEqualTo("pending");

        assertThat(counts(run(day.plusDays(1)))).isEqualTo("lines 0, matched 0, resolved 1, discrepancies 0");

        assertThat(OUTSIDE.charges.get(charge.reference()).status()).isEqualTo("failed");
    }

    /** The other half of gap 1's fix: the wider window must not call those that yesterday's file did settle missing. */
    @Test
    void aChargeThatTheDayBeforesFileSettledIsNotMissingFromTheNextOne() {
        var charge = known(charge(2000, at(day, "23:59:45")), "succeeded");
        file(day, line(charge));
        run(day);
        assertThat(counts(run(day.plusDays(1)))).isEqualTo("lines 0, matched 0, resolved 0, discrepancies 0");
        assertThat(discrepancies(charge)).isEmpty();
    }

    @Test
    void norWhenTheDayBeforesFileHasNotBeenProcessedYet() {
        var paid = known(charge(2000, at(day, "23:59:45")), "succeeded");
        var open = known(charge(2100, at(day, "23:59:46")), "pending");
        file(day, line(paid), line(open));

        assertThat(counts(run(day.plusDays(1)))).isEqualTo("lines 0, matched 0, resolved 1, discrepancies 0");

        assertThat(discrepancies(paid)).isEmpty();
        assertThat(OUTSIDE.charges.get(open.reference()).status()).isEqualTo("succeeded");
        assertThat(OUTSIDE.asked(open.reference())).doesNotContain("network reversal");
    }

    /** The line came with yesterday's file, which only this run has read, and our copy of the charge is behind. */
    @Test
    void aChargeListedYesterdayIsComparedLikeOneListedToday() {
        var failed = known(charge(2000, at(day, "23:59:45")), "pending");
        atPaymentService(failed, "failed");
        var open = known(charge(2100, at(day, "23:59:46")), "pending");
        var booked = known(charge(2200, at(day, "23:59:47")), "pending");
        atPaymentService(booked, "succeeded");
        file(day, line(failed), line(open, 1900), line(booked, 2100));

        assertThat(counts(run(day.plusDays(1)))).isEqualTo("lines 0, matched 0, resolved 1, discrepancies 3");

        assertThat(summary(discrepancies(failed).getFirst()))
                .isEqualTo("charged_but_failed failed 2000 usd / approved 2000 usd open null");
        assertThat(summary(discrepancies(open).getFirst()))
                .isEqualTo("amount_mismatch succeeded 2100 usd / approved 1900 usd open null");
        assertThat(summary(discrepancies(booked).getFirst()))
                .isEqualTo("amount_mismatch succeeded 2200 usd / approved 2100 usd open null");
    }

    /** Gap 5: failing it first would free the customer to pay again while the network may still charge. */
    @Test
    void anOpenChargeWithoutALineIsReversedAtTheNetworkBeforeItIsFailed() {
        var charge = known(charge(2000, at(day, "10:00:00")), "pending");

        assertThat(counts(run(day))).isEqualTo("lines 0, matched 0, resolved 1, discrepancies 0");

        assertThat(OUTSIDE.asked(charge.reference()))
                .containsExactly("payments charge", "network reversal", "payments resolution");
        var resolution = OUTSIDE.resolution(charge.reference());
        assertThat(resolution.path("status").asString()).isEqualTo("failed");
        assertThat(resolution.path("declineCode").asString()).isEqualTo("not_settled");
        assertThat(resolution.path("resolvedBy").asString()).isEqualTo("settlement");
        assertThat(OUTSIDE.calls.stream().filter(c -> c.what().equals("resolution") && charge.reference().equals(c.reference())))
                .singleElement().satisfies(c -> assertThat(c.traceparent()).startsWith("00-4bf92f3577b34da6a3ce929d0e0e4736-"));
    }

    @Test
    void anOpenChargeWithALineSucceeded() {
        var charge = known(charge(2000, at(day, "10:00:00")), "pending");
        file(day, line(charge));
        assertThat(counts(run(day))).isEqualTo("lines 1, matched 0, resolved 1, discrepancies 0");
        assertThat(OUTSIDE.charges.get(charge.reference()).status()).isEqualTo("succeeded");
        assertThat(OUTSIDE.resolution(charge.reference()).path("authCode").asString()).isEqualTo("014467");
    }

    @Test
    void ourCopyMayBeBehindSoPaymentServiceIsAskedBeforeAnythingIsCalledADiscrepancy() {
        var notYetCopied = charge(2000, at(day, "10:00:00"));
        atPaymentService(notYetCopied, "succeeded");
        var stillOpenInOurCopy = known(charge(2100, at(day, "10:00:01")), "pending");
        atPaymentService(stillOpenInOurCopy, "failed");
        file(day, line(notYetCopied));

        assertThat(counts(run(day))).isEqualTo("lines 1, matched 1, resolved 0, discrepancies 0");

        assertThat(OUTSIDE.asked(stillOpenInOurCopy.reference())).containsExactly("payments charge");
    }

    @Test
    void whatTheNetworkChargedAndWeDidNotBookIsForAPerson() {
        var failed = known(charge(2000, at(day, "10:00:00")), "failed");
        var stranger = charge(2100, at(day, "10:00:01"));
        file(day, line(failed), line(stranger));

        assertThat(counts(run(day))).isEqualTo("lines 2, matched 0, resolved 0, discrepancies 2");

        assertThat(summary(discrepancies(failed).getFirst()))
                .isEqualTo("charged_but_failed failed 2000 usd / approved 2000 usd open null");
        assertThat(summary(discrepancies(stranger).getFirst()))
                .isEqualTo("unknown_reference null / approved 2100 usd open null");
        assertThat(open(stranger)).as("paid for and never booked").isEqualTo(-2100);
        assertTotalsAreZero();
    }

    @Test
    void aChargeSettledTheOtherWayWhileItWasReversedIsADiscrepancy() {
        var charge = known(charge(2000, at(day, "10:00:00")), "pending");
        OUTSIDE.beforeResolution.put(charge.reference(), "succeeded");

        assertThat(counts(run(day))).isEqualTo("lines 0, matched 0, resolved 0, discrepancies 1");

        assertThat(summary(discrepancies(charge).getFirst()))
                .isEqualTo("settled_differently succeeded 2000 usd / reversed 2000 usd open null");
    }

    @Test
    void oneRunPerDayAtATime() throws Exception {
        var held = new CountDownLatch(1);
        OUTSIDE.held.put(day, held);
        var go = new CountDownLatch(1);
        List<Answer> answers;
        try (var operators = Executors.newVirtualThreadPerTaskExecutor()) {
            var asked = java.util.stream.IntStream.range(0, 6).mapToObj(i -> operators.submit(() -> {
                go.await();
                return start(day);
            })).toList();
            go.countDown();
            answers = new java.util.ArrayList<>();
            for (var answer : asked) {
                answers.add(answer.get());
            }
        }
        var started = answers.stream().filter(a -> a.status() == 202).toList();
        assertThat(started).hasSize(1);
        assertThat(answers).filteredOn(a -> a.status() != 202).hasSize(5).allSatisfy(a -> {
            assertThat(a.status()).isEqualTo(409);
            assertThat(a.code()).isEqualTo("settlement-running");
            assertThat(a.body().path("runId")).isEqualTo(started.getFirst().body().path("id"));
        });
        assertThat(count("SELECT count(*) FROM settlement_runs WHERE settlement_date = ?", java.sql.Date.valueOf(day))).isOne();
        held.countDown();
        assertThat(finished(started.getFirst()).path("state").asString()).isEqualTo("done");
    }

    @Test
    void aRunWhoseProcessDiedIsTakenOverAfterTwoMinutes() {
        long dead = jdbc.sql("INSERT INTO settlement_runs (settlement_date, started_by, alive_at) "
                + "VALUES (?, 'schedule', now() - interval '110 seconds') RETURNING id").param(day).query(Long.class).single();
        assertThat(start(day).code()).isEqualTo("settlement-running");

        jdbc.sql("UPDATE settlement_runs SET alive_at = now() - interval '121 seconds' WHERE id = ?").param(dead).update();

        assertThat(run(day).path("state").asString()).isEqualTo("done");
        assertThat(text("SELECT state || ' ' || error FROM settlement_runs WHERE id = ?", dead)).isEqualTo("failed interrupted");
    }

    @Test
    void aRunWithoutAnAnswerFromTheNetworkFailsAndCanBeRepeated() {
        OUTSIDE.missingFiles.add(day);
        var failed = run(day);
        assertThat(failed.path("state").asString()).isEqualTo("failed");
        assertThat(failed.path("error").asString()).isEqualTo("card-network-unavailable");
        assertThat(failed.path("lines").isNull()).isTrue();

        OUTSIDE.missingFiles.remove(day);
        assertThat(run(day).path("state").asString()).isEqualTo("done");
    }

    @Test
    void theScheduleRunsYesterdayOnceHoweverManyInstancesWakeUp() {
        var yesterday = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        for (int i = 0; i < 3; i++) {
            runner.daily();
        }
        assertThat(count("SELECT count(*) FROM settlement_runs WHERE settlement_date = ?", java.sql.Date.valueOf(yesterday)))
                .as("switched off in these tests").isZero();
        var scheduled = new SettlementRunner(runs, settlement, traces, enabled());
        for (int i = 0; i < 3; i++) {
            scheduled.daily();
            await().until(() -> runs.completed(yesterday));
        }
        assertThat(count("SELECT count(*) FROM settlement_runs WHERE settlement_date = ? AND started_by = 'schedule'",
                java.sql.Date.valueOf(yesterday))).isOne();
    }

    @Autowired
    Settlement settlement;
    @Autowired
    TraceContexts traces;

    private static ReconciliationProperties enabled() {
        return new ReconciliationProperties(null, null, null, null,
                new ReconciliationProperties.Settlement(Duration.ZERO, true, ""));
    }

    // ── helpers ──

    private static java.time.Instant at(LocalDate date, String time) {
        return date.atTime(LocalTime.parse(time)).toInstant(ZoneOffset.UTC);
    }

    private static void file(LocalDate date, Line... lines) {
        OUTSIDE.files.put(date, List.of(lines));
    }

    private static Line line(Charge charge) {
        return line(charge, charge.amount());
    }

    private static Line line(Charge charge, long amount) {
        return new Line(charge.reference(), charge.paymentIntent(), charge.merchantId(), amount, charge.currency());
    }

    private Answer start(LocalDate date) {
        return asOperator("/operator/settlement-runs", "{\"date\":\"" + date + "\"}");
    }

    private JsonNode run(LocalDate date) {
        var started = start(date);
        assertThat(started.status()).as(started.body().toString()).isEqualTo(202);
        assertThat(started.body().path("state").asString()).isEqualTo("running");
        return finished(started);
    }

    private JsonNode finished(Answer started) {
        var id = started.body().path("id").asString();
        return await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(20)).until(() ->
                items(asOperator("/operator/settlement-runs")).stream().filter(r -> r.path("id").asString().equals(id))
                        .findFirst().orElseThrow(), r -> !r.path("state").asString().equals("running"));
    }

    private static String counts(JsonNode run) {
        return "lines " + run.path("lines").asInt() + ", matched " + run.path("matched").asInt() + ", resolved "
                + run.path("resolved").asInt() + ", discrepancies " + run.path("discrepancies").asInt();
    }

    private List<JsonNode> discrepancies(Charge charge) {
        return items(asOperator("/operator/discrepancies?state=all&limit=100")).stream()
                .filter(d -> d.path("reference").asString().equals(charge.reference())).toList();
    }

    private static String summary(JsonNode d) {
        return d.path("kind").asString() + " " + side(d.path("ours")) + " / " + side(d.path("theirs")) + " "
                + d.path("state").asString() + " " + (d.path("closedBecause").isNull() ? null : d.path("closedBecause").asString());
    }

    private static String side(JsonNode side) {
        return side.isNull() ? "null" : side.path("status").asString() + " " + side.path("amount").asLong() + " "
                + side.path("currency").asString();
    }

    /** The charge's open amount in the clearing account; zero when it isn't listed. */
    private long open(Charge charge) {
        String cursor = null;
        do {
            var page = asOperator("/operator/ledger/open-items?limit=100" + (cursor == null ? "" : "&cursor=" + cursor));
            for (var item : items(page)) {
                if (item.path("reference").asString().equals(charge.reference())) {
                    assertThat(item.path("paymentIntent").asString()).isEqualTo(charge.paymentIntent());
                    return item.path("amount").asLong();
                }
            }
            cursor = page.body().path("nextCursor").isNull() ? null : page.body().path("nextCursor").asString();
        } while (cursor != null);
        return 0;
    }

    private List<JsonNode> journals(Charge... charges) {
        return Arrays.stream(charges).flatMap(c ->
                items(asOperator("/operator/ledger/journals?reference=" + c.reference())).stream()).toList();
    }

    private void assertTotalsAreZero() {
        var ledger = asOperator("/operator/ledger").body();
        assertThat(ledger.path("totals").valueStream()).isNotEmpty().allSatisfy(t -> assertThat(t.path("amount").asLong()).isZero());
        assertThat(ledger.path("journals").asLong()).isPositive();
    }
}
