package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.unreached;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.cashouts.CashOuts;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Api.Reply;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FakeWallet.Place;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FundingTest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Postgres;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Together;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.TraceContexts;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The worker against everybody else: live requests, events and other workers, at the same moment (PLAN.md, risk 2). */
class SettlingTest extends FundingTest {

    @Autowired
    private Requests requests;
    @Autowired
    private CashOuts cashOuts;
    @Autowired
    private Worker worker;
    @Autowired
    private List<Settling> settlings;
    @Autowired
    private TraceContexts traces;
    @Autowired
    private FundingProperties properties;
    @Autowired
    private DataSource dataSource;

    @AfterEach
    void workAgain() {
        if (!worker.isRunning()) {
            worker.start();
        }
    }

    private String sent(Person person, long amount) {
        var reply = api.cashOut(person, Ids.next("k"), amount);
        assertThat(reply.text("status")).isEqualTo("sent");
        return reply.text("id");
    }

    @Test
    void anEventThatArrivesDuringThePayoutCall() {
        var ada = person(5_000);
        Reply answer;
        String id;
        try (var gate = NETWORK.stopAfter("payout", ada.bankAtNetwork())) {
            var request = Together.start(1, i -> api.cashOut(ada, "k", 2_000));
            gate.awaitArrival();
            id = recorded(ada, "cash_outs");
            NETWORK.settle(id, "paid");
            api.event("payout.paid", id);
            awaitStatus(id, "paid");                    // while the request still waits for its answer
            gate.letGo();
            answer = Together.results(request).getFirst();
        }
        assertThat(answer.text("status")).as("the late answer, processing, changes nothing").isEqualTo("paid");
        assertThat(answer.steps()).containsExactly("requested", "on_hold", "paid");
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold", "cash_out_paid");
        assertThat(NETWORK.count(id)).isOne();
    }

    @Test
    void anEventThatArrivesDuringAPayoutCallThatIsNeverAnswered() {
        var ada = person(5_000);
        Reply answer;
        String id;
        NETWORK.on("payout", ada.bankAtNetwork(), effect -> {
            effect.get();
            var reference = recorded(ada, "cash_outs");
            NETWORK.settle(reference, "failed");
            api.event("payout.failed", reference);
            awaitStatus(reference, "given_back");
            return com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.Answer.problem(504, "network-quiet");
        });
        answer = api.cashOut(ada, "k", 2_000);
        id = answer.text("id");
        assertThat(answer.text("status")).isEqualTo("given_back");
        assertThat(column(id, "next_check_at")).isNull();
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
    }

    @Test
    void twoEventsAtOnce() {
        var ada = person(5_000);
        var id = sent(ada, 2_000);
        NETWORK.settle(id, "paid");
        assertThat(Together.run(8, i -> api.event("payout.paid", id))).allMatch(reply -> reply.status() == 204);
        awaitStatus(id, "paid");
        awaitRest(id, 1);
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold", "cash_out_paid");
    }

    /** J8.2. */
    @Test
    void oneEventTwiceUnderTwoIds() {
        var ada = person(0);
        var id = api.topUp(ada, "k", 1_000).text("id");
        NETWORK.settle(id, "succeeded");
        api.event("charge.succeeded", id);
        awaitStatus(id, "credited");
        int asked = questions(id);
        api.event("charge.succeeded", id);
        awaitRest(id, asked + 1);
        assertThat(status(id)).isEqualTo("credited");
        assertThat(WALLET.kinds(id)).containsExactly("top_up");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(1_000, 0, 0));
    }

    @Test
    void theSameEventAgainChangesNothing() {
        var ada = person(0);
        var id = api.topUp(ada, "k", 1_000).text("id");
        var event = Ids.next("evt_");
        NETWORK.settle(id, "succeeded");
        api.event(event, "charge.succeeded", id);
        awaitStatus(id, "credited");
        awaitRest(id, 1);
        int asked = questions(id);
        assertThat(api.event(event, "charge.succeeded", id).status()).isEqualTo(204);
        assertThat(column(id, "next_check_at")).as("it isn't even asked about").isNull();
        assertThat(questions(id)).isEqualTo(asked);
    }

    /** Events out of order: what the network answers is what counts, not which came last. */
    @Test
    void paidAfterFailed_asEvents() {
        for (var truth : List.of("paid", "failed")) {
            for (var order : List.of(List.of("payout.failed", "payout.paid"), List.of("payout.paid", "payout.failed"))) {
                var ada = person(5_000);
                var id = sent(ada, 2_000);
                NETWORK.settle(id, truth);
                order.forEach(type -> api.event(type, id));
                awaitStatus(id, truth.equals("paid") ? "paid" : "given_back");
                awaitRest(id, 1);
                assertThat(WALLET.place(ada.accountId())).as("%s, events %s", truth, order).isEqualTo(
                        truth.equals("paid") ? new Place(3_000, 0, 2_000) : new Place(5_000, 0, 0));
            }
        }
    }

    /** The network changes its mind about something that has ended: the money doesn't move twice. The books show it. */
    @Test
    void paidAfterFailed_andFailedAfterPaid_asTheNetworksWord() {
        for (var words : List.of(List.of("failed", "paid"), List.of("paid", "failed"))) {
            var ada = person(5_000);
            var id = sent(ada, 2_000);
            NETWORK.settle(id, words.getFirst());
            api.event("payout." + words.getFirst(), id);
            var ended = words.getFirst().equals("paid") ? "paid" : "given_back";
            awaitStatus(id, ended);
            var before = WALLET.place(ada.accountId());
            var learned = column(id, "learned_by");
            NETWORK.settle(id, words.getLast());
            int asked = questions(id);
            api.event("payout." + words.getLast(), id);
            awaitRest(id, asked + 1);
            assertThat(status(id)).isEqualTo(ended);
            assertThat(column(id, "learned_by")).isEqualTo(learned);
            assertThat(WALLET.kinds(id)).hasSize(2);
            assertThat(WALLET.place(ada.accountId())).isEqualTo(before);
        }
    }

    /** The round under way has asked already, and writes down what it heard after the event has come. */
    @Test
    void anEventThatArrivesDuringALookupIsNotLost() {
        var ada = person(5_000);
        var id = sent(ada, 2_000);
        worker.stop();                                  // the round is the test's, so that no other can follow it
        NETWORK.settle(id, "paid");
        due(id);
        var claim = requests.claim(Kind.CASH_OUT, 10).stream().filter(c -> c.request().id().equals(id)).findFirst()
                .orElseThrow();
        try (var gate = WALLET.stopAfter("cash_out_paid", ada.accountId())) {
            var round = Together.start(1, i -> {
                cashOuts.round(claim);
                return i;
            });
            gate.awaitArrival();                        // it has heard "paid", and is about to write that down
            NETWORK.settle(id, "returned");
            api.event("payout.returned", id);
            gate.letGo();
            Together.results(round);
        }
        assertThat(status(id)).isEqualTo("paid");
        worker.start();
        awaitStatus(id, "returned");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
    }

    @Test
    void twoWorkersOnOneRow_oneGetsIt() {
        worker.stop();
        var ada = person(5_000);
        for (int round = 0; round < 5; round++) {
            var id = sent(ada, 100);
            due(id);
            var claims = new ArrayList<Requests.Claim>();
            Together.run(8, i -> requests.claim(Kind.CASH_OUT, 10)).forEach(claims::addAll);
            assertThat(claims).filteredOn(c -> c.request().id().equals(id)).hasSize(1);
            assertThat(questions(id)).isOne();
        }
    }

    @Test
    void aRowSomebodyHasDoesNotHoldUpTheOthers() throws Exception {
        worker.stop();
        var ada = person(5_000);
        var taken = sent(ada, 100);
        var free = sent(ada, 100);
        due(taken);
        due(free);
        try (var other = java.sql.DriverManager.getConnection(Postgres.url("funding"), "postgres", "postgres")) {
            other.setAutoCommit(false);
            other.createStatement().execute("SELECT 1 FROM cash_outs WHERE id = '" + taken + "' FOR UPDATE");
            long start = System.nanoTime();
            assertThat(requests.claim(Kind.CASH_OUT, 10)).extracting(c -> c.request().id()).contains(free).doesNotContain(taken);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
            other.rollback();
        }
    }

    /** 5 s, 10 s, 20 s ... and never longer than the maximum; a hold isn't tried again while a try may be under way. */
    @Test
    void theWaitDoublesUpToTheMaximum() {
        worker.stop();
        var ada = person(5_000);
        var id = sent(ada, 100);
        var waits = new ArrayList<Long>();
        for (int i = 0; i < 12; i++) {
            due(id);
            requests.claim(Kind.CASH_OUT, 10);
            waits.add(count("SELECT round(extract(epoch FROM next_check_at - now()))::bigint FROM cash_outs WHERE id = ?", id));
        }
        assertThat(waits).startsWith(5L, 10L, 20L, 40L, 80L).endsWith(3600L, 3600L);

        WALLET.on("cash_out_hold", ada.accountId(), unreached());
        var unheld = api.cashOut(ada, "unheld", 100).text("id");
        due(unheld);
        requests.claim(Kind.CASH_OUT, 10);
        assertThat(count("SELECT round(extract(epoch FROM next_check_at - now()))::bigint FROM cash_outs WHERE id = ?", unheld))
                .isEqualTo(30);
    }

    /** Two rounds about one cash-out, side by side: the second, started by an event, ends first. */
    @Test
    void twoRoundsAtOnceBookItOnce() {
        var ada = person(5_000);
        var id = sent(ada, 2_000);
        NETWORK.settle(id, "paid");
        try (var gate = NETWORK.stopAfter("find", id)) {
            due(id);
            gate.awaitArrival();
            api.event("payout.paid", id);
            awaitStatus(id, "paid");
        }
        awaitRest(id, 2);
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold", "cash_out_paid");
        assertThat(column(id, "learned_by")).as("the second one learned it").isEqualTo("event");
    }

    @Test
    void noConnectionIsHeldWhileAsking() throws Exception {
        var ada = person(5_000);
        var ids = List.of(sent(ada, 100), sent(ada, 200), sent(ada, 300), sent(ada, 400));
        var gates = ids.stream().map(id -> NETWORK.stopBefore("find", id)).toList();
        try {
            ids.forEach(this::due);
            gates.forEach(com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.Gate::awaitArrival);
            var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
            await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(2)).pollInterval(Duration.ofMillis(10))
                    .until(() -> pool.getActiveConnections() <= 1);        // the poller's own, for a moment
        } finally {
            gates.forEach(com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.Gate::close);
        }
    }

    /** Many of one kind, each slow: one of the other kind doesn't wait until they are through. */
    @Test
    void neitherKindKeepsTheOtherWaiting() {
        for (boolean manyTopUps : new boolean[] {true, false}) {
            var ada = person(5_000);
            var many = new ArrayList<String>();
            for (int i = 0; i < 16; i++) {
                many.add(manyTopUps ? api.topUp(ada, "t" + i, 100).text("id") : sent(ada, 100));
            }
            var one = manyTopUps ? sent(ada, 100) : api.topUp(ada, "one", 100).text("id");
            many.forEach(id -> NETWORK.on("find", id, effect -> {
                Thread.sleep(200);
                return effect.get();
            }));
            worker.stop();
            many.forEach(this::due);
            due(one);
            worker.start();
            await().pollInterval(Duration.ofMillis(5)).until(() -> NETWORK.calls("find", one) == 1);
            assertThat(many.stream().filter(id -> NETWORK.calls("find", id) > 0).count())
                    .as("asked about before the other kind had its turn").isLessThan(16);
            NETWORK.reset();
        }
    }

    /** After an outage hundreds are due at once: they are asked about as fast as workers get free, not four per poll. */
    @Test
    void aBacklogDoesNotWaitForTheNextPoll() {
        worker.stop();
        var ada = person(50_000);
        var backlog = new ArrayList<String>();
        for (int i = 0; i < 40; i++) {
            backlog.add(sent(ada, 100));
        }
        backlog.forEach(this::due);
        var settle = properties.settle();
        var rare = new Worker(requests, settlings, traces, new FundingProperties(properties.wallet(), properties.network(),
                properties.webhook(), new FundingProperties.Settle(Duration.ofMinutes(1), settle.workers(), settle.firstCheck(),
                        settle.checkBase(), settle.checkMax(), settle.giveUpAfter()), properties.books()));
        rare.start();
        try {
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(backlog).allMatch(id -> NETWORK.calls("find", id) == 1));
        } finally {
            rare.stop();
        }
    }

    /** Gap 15: a slow answer about one doesn't keep the others waiting. */
    @Test
    void aSlowLookupDelaysNobodyElse() {
        var ada = person(5_000);
        var slow = sent(ada, 100);
        var quick = sent(ada, 200);
        NETWORK.settle(quick, "paid");
        try (var gate = NETWORK.stopBefore("find", slow)) {
            due(slow);
            gate.awaitArrival();
            due(quick);
            awaitStatus(quick, "paid");
            assertThat(status(slow)).isEqualTo("sent");
        }
    }
}
