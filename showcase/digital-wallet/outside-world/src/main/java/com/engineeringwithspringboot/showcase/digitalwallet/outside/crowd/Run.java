package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.Ledger;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.State;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.Told;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Ids;
import java.time.Instant;
import java.util.List;

/** The run under way: counters only, whatever its size. Written by the customers, read by whoever watches. */
final class Run {

    final String id = Ids.next("run_");
    final Kind kind;
    final String shop;
    final List<String> people;
    private final Instant startedAt = Instant.now();

    private State state = State.PREPARING;
    private Instant firstPaymentAt;
    private Ending ending;
    private Long balanceBefore;
    private long received;
    private boolean ledgerFinal;

    private int payments;
    private int paid;
    private long paidAmount;
    private int repeated;
    private int refused;
    private int failed;
    private int givenUp;
    private int retries;

    private Run(Kind kind, String shop, List<String> people) {
        this.kind = kind;
        this.shop = shop;
        this.people = people;
    }

    static Run lunchRush(String shop) {
        return new Run(Kind.LUNCH_RUSH, shop, List.of());
    }

    static Run backAndForth(List<String> people) {
        return new Run(Kind.BACK_AND_FORTH, null, List.copyOf(people));
    }

    /** Whose balances tell what moved. */
    List<String> watched() {
        return kind == Kind.LUNCH_RUSH ? List.of(shop) : people;
    }

    synchronized void paying(long balance) {
        balanceBefore = balance;
        firstPaymentAt = Instant.now();
        state = State.PAYING;
    }

    synchronized void finishing() {
        if (state == State.PAYING) {
            state = State.FINISHING;
        }
    }

    synchronized void done() {
        ending = new Ending(State.DONE, Instant.now(), null);
    }

    synchronized void failed(String why) {
        ending = new Ending(State.FAILED, Instant.now(), why);
    }

    synchronized void started() {
        payments++;
    }

    synchronized void sentAgain() {
        retries++;
    }

    synchronized void told(Outcome outcome, long amount) {
        switch (outcome) {
            case PAID -> {
                paid++;
                paidAmount += amount;
            }
            case PAID_BEFORE -> {
                paid++;
                repeated++;
                paidAmount += amount;
            }
            case REFUSED -> refused++;
            case FAILED -> failed++;
            case GIVEN_UP -> givenUp++;
        }
    }

    /** The balances as they are now. They are final once every payment has its answer. */
    synchronized void balanceIs(long balance, boolean last) {
        if (!ledgerFinal) {                          // a slower look that began earlier changes nothing
            received = balance - balanceBefore;
            ledgerFinal = last;
        }
    }

    synchronized boolean underWay() {
        return firstPaymentAt != null && ending == null;
    }

    /** For the database: everything there is, at one moment. */
    synchronized Snapshot snapshot() {
        return new Snapshot(ending == null ? now(state, null, null) : now(ending.state(), ending.at(), ending.error()),
                balanceBefore, ledgerFinal);
    }

    /** For whoever watches. That it has ended is told from the database: once it is saved, the next run can begin. */
    synchronized CrowdRun view() {
        return now(state, null, null);
    }

    private CrowdRun now(State state, Instant endedAt, String error) {
        var told = new Told(payments, paid, paidAmount, repeated, refused, failed,
                payments - paid - refused - failed - givenUp, givenUp, retries);
        var known = firstPaymentAt != null && (endedAt == null || ledgerFinal);
        var ledger = known ? Ledger.of(kind, received, paidAmount) : null;
        return new CrowdRun(id, kind, state, shop, people, startedAt, firstPaymentAt, endedAt, error, told, ledger);
    }

    private record Ending(State state, Instant at, String error) {
    }

    /** @param ledgerFinal whether the ledger was read after the last payment had its answer */
    record Snapshot(CrowdRun run, Long balanceBefore, boolean ledgerFinal) {
    }

    /** What a customer was told about one payment. */
    enum Outcome {
        PAID,
        /** The first answer was lost, and the repeated request heard that it had been paid. */
        PAID_BEFORE,
        REFUSED, FAILED, GIVEN_UP
    }
}
