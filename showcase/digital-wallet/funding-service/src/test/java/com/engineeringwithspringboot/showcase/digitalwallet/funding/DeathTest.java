package com.engineeringwithspringboot.showcase.digitalwallet.funding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FakeNetwork;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FakeWallet;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FakeWallet.Place;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Postgres;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Process;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * funding-service is killed (SIGKILL, a process of its own) between each pair of steps, and started again. Nobody presses
 * anything; the money ends in one place, and the network has been asked for it once.
 */
class DeathTest {

    private static final String DATABASE = Postgres.another("funding_killed");
    private static final FakeWallet WALLET = new FakeWallet();
    private static final FakeNetwork NETWORK = new FakeNetwork();
    private static final JdbcClient JDBC = JdbcClient.create(
            new DriverManagerDataSource(DATABASE, "funding", Postgres.PASSWORD));
    private static Process service = start();

    private static Process start() {
        return Process.start(DATABASE, WALLET.url(), NETWORK.url());
    }

    @AfterAll
    static void stop() {
        service.kill();
    }

    /** The moment is a call to the wallet or the network: before it had its effect there, or after, its answer not yet here. */
    private static Stub.Gate stop(Stub stub, boolean after, String operation, String who) {
        return after ? stub.stopAfter(operation, who) : stub.stopBefore(operation, who);
    }

    private static void killAt(Stub.Gate gate) {
        gate.awaitArrival();
        service.kill();
        gate.drop();
        WALLET.reset();
        NETWORK.reset();
        service = start();
    }

    private static String only(Person person, String table) {
        return await().until(() -> JDBC.sql("SELECT id FROM " + table + " WHERE user_id = ?").param(person.userId())
                .query(String.class).optional().orElse(null), java.util.Objects::nonNull);
    }

    private static void ends(String id, String table, String status) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(50)).untilAsserted(() -> assertThat(
                JDBC.sql("SELECT status FROM " + table + " WHERE id = ?").param(id).query(String.class).single())
                .isEqualTo(status));
    }

    @ParameterizedTest(name = "a cash-out, {0} {1}")
    @CsvSource({"cash_out_hold, before", "cash_out_hold, after", "payout, before", "payout, after"})
    void duringACashOutsRequest(String step, String when) {
        var ada = Person.with(5_000, WALLET, JDBC);
        boolean hold = step.equals("cash_out_hold");
        var gate = stop(hold ? WALLET : NETWORK, when.equals("after"), step, hold ? ada.accountId() : ada.bankAtNetwork());
        Thread.startVirtualThread(() -> service.api().cashOut(ada, "k", 2_000));
        killAt(gate);

        var id = only(ada, "cash_outs");
        await().atMost(Duration.ofSeconds(20)).until(() -> NETWORK.of(id) != null);
        NETWORK.settle(id, "paid");
        ends(id, "cash_outs", "paid");
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold", "cash_out_paid");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 0, 2_000));
        assertThat(NETWORK.count(id)).isOne();

        var again = service.api().cashOut(ada, "k", 2_000);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.text("id")).isEqualTo(id);
        assertThat(NETWORK.count(id)).isOne();
    }

    @ParameterizedTest(name = "a cash-out that is {0}, {2} {3}")
    @CsvSource({"paid, paid, cash_out_paid, before", "paid, paid, cash_out_paid, after",
            "failed, given_back, cash_out_given_back, after", "returned, returned, cash_out_returned, after"})
    void whileACashOutIsSettled(String word, String status, String step, String when) {
        var ada = Person.with(5_000, WALLET, JDBC);
        var gate = stop(WALLET, when.equals("after"), step, ada.accountId());
        var id = service.api().cashOut(ada, "k", 2_000).text("id");
        NETWORK.settle(id, word);
        killAt(gate);

        ends(id, "cash_outs", status);
        assertThat(WALLET.place(ada.accountId())).isEqualTo(
                word.equals("paid") ? new Place(3_000, 0, 2_000) : new Place(5_000, 0, 0));
        assertThat(WALLET.kinds(id)).doesNotHaveDuplicates();
        assertThat(NETWORK.count(id)).isOne();
    }

    @ParameterizedTest(name = "a top-up, charge {0}")
    @CsvSource({"before", "after"})
    void duringATopUpsRequest(String when) {
        var ada = Person.with(0, WALLET, JDBC);
        var gate = stop(NETWORK, when.equals("after"), "charge", ada.cardAtNetwork());
        Thread.startVirtualThread(() -> service.api().topUp(ada, "k", 2_000));
        killAt(gate);

        var id = only(ada, "top_ups");
        await().atMost(Duration.ofSeconds(20)).until(() -> NETWORK.of(id) != null);
        NETWORK.settle(id, "succeeded");
        ends(id, "top_ups", "credited");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(2_000, 0, 0));
        assertThat(NETWORK.count(id)).isOne();
    }

    @Test
    void betweenACreditAndWritingItDown() {
        var ada = Person.with(0, WALLET, JDBC);
        var gate = WALLET.stopAfter("top_up", ada.accountId());
        var id = service.api().topUp(ada, "k", 2_000).text("id");
        NETWORK.settle(id, "succeeded");
        killAt(gate);

        ends(id, "top_ups", "credited");
        assertThat(WALLET.kinds(id)).containsExactly("top_up");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(2_000, 0, 0));
        assertThat(NETWORK.count(id)).isOne();
    }
}
