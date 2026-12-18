package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.Customers.NotReady;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.Pennywell.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.InvalidInput;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.NotFound;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.PollLog;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused.Code;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * A crowd of customers, one run at a time. It knows Pennywell's public API and nothing else of it. A run's counters are
 * kept here while it lasts and saved every second, so a restart ends the run but doesn't forget it.
 */
@Component
class Crowd implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(Crowd.class);
    private static final long SAVE_EVERY = 1000;

    private final Runs runs;
    private final Pennywell pennywell;
    private final Customers customers;
    private final Payers payers;
    private final OutsideProperties.Crowd properties;
    private final ExecutorService players = Executors.newVirtualThreadPerTaskExecutor();
    private final ReentrantLock looking = new ReentrantLock();
    private final PollLog saves = new PollLog(log, "the crowd's tally");
    private final AtomicReference<Run> current = new AtomicReference<>();

    Crowd(Runs runs, Pennywell pennywell, Customers customers, Payers payers, OutsideProperties properties) {
        this.runs = runs;
        this.pennywell = pennywell;
        this.customers = customers;
        this.payers = payers;
        this.properties = properties.crowd();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (runs.abandon("the outside world was restarted during this run") > 0) {
            log.info("a run was under way when the outside world stopped; it has ended as failed");
        }
    }

    CrowdRun lunchRush(String shop) {
        refuseWhileBusy();
        if (!lookUp(shop).kind().equals("shop")) {
            throw new InvalidInput("shop", "must be a shop's handle");
        }
        var run = Run.lunchRush(shop);
        return start(run, () -> {
            var ready = customers.ready(run.id);
            run.paying(balanceBefore(run));
            payers.rush(run, ready);
        });
    }

    CrowdRun backAndForth(List<String> handles) {
        refuseWhileBusy();
        var one = lookUp(handles.getFirst());
        var other = lookUp(handles.getLast());
        var run = Run.backAndForth(handles);
        return start(run, () -> {
            run.paying(balanceBefore(run));
            payers.backAndForth(run, one, other);
        });
    }

    /** Newest first. Only the one under way has news from the ledger. */
    List<CrowdRun> latest() {
        return runs.latest().stream().map(saved -> {
            var run = current.get();
            return run != null && run.id.equals(saved.run().id()) ? look(run) : saved.run();
        }).toList();
    }

    CrowdRun find(String id) {
        var run = current.get();
        if (run != null && run.id.equals(id)) {
            return look(run);
        }
        var saved = runs.find(id).orElseThrow(() -> new NotFound("no such run"));
        if (saved.run().firstPaymentAt() == null || saved.ledgerFinal()) {
            return saved.run();
        }
        // It ended without a last look at the ledger: Pennywell didn't answer, or the outside world was restarted.
        return balances(watched(saved.run())).map(balance -> {
            runs.saveLedger(id, balance - saved.balanceBefore());
            return runs.find(id).orElse(saved).run();
        }).orElse(saved.run());
    }

    private interface Play {
        void run() throws InterruptedException;
    }

    private CrowdRun start(Run run, Play play) {
        var begun = run.view();
        runs.add(begun);                                              // refuses when another has just begun
        current.set(run);
        players.execute(() -> {
            try {
                play(run, play);
                saveToTheEnd(run);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();                    // stopping; the next start ends the run
            }
        });
        players.execute(() -> {
            try {
                while (current.get() == run) {
                    save(run);
                    Thread.sleep(SAVE_EVERY);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        return begun;
    }

    private void play(Run run, Play play) throws InterruptedException {
        try {
            play.run();
            run.finishing();
            lastLook(run);
            run.done();
        } catch (NotReady e) {
            run.failed(e.getMessage());
        } catch (RuntimeException e) {
            log.error("{} ended in an error", run.id, e);
            run.failed("an error in the outside world; its log has it");
        }
        log.info("{} ({}): {}", run.id, run.kind.text(), run.snapshot().run());
    }

    /** The run is over for everybody once it is saved; until then it is still the one under way. */
    private void saveToTheEnd(Run run) throws InterruptedException {
        while (!save(run)) {
            Thread.sleep(SAVE_EVERY);
        }
        current.compareAndSet(run, null);                             // the next may have begun already
    }

    /** The tally is taken once it is this save's turn, so an older one never replaces a newer. */
    private synchronized boolean save(Run run) {
        var saved = new boolean[1];
        saves.poll(() -> {
            runs.save(run.snapshot());
            saved[0] = true;
        });
        return saved[0];
    }

    private void refuseWhileBusy() {
        if (runs.oneIsUnderWay()) {
            throw Runs.busy();
        }
    }

    private Person lookUp(String handle) {
        var answer = pennywell.people(handle);
        if (answer.status() != 200) {
            throw new Refused(Code.PENNYWELL_UNAVAILABLE, "Pennywell didn't say who that is; try again in a moment");
        }
        return Pennywell.named(handle, answer).orElseThrow(() -> new NotFound("nobody has this handle"));
    }

    private long balanceBefore(Run run) throws InterruptedException {
        for (long waited = 0; waited < properties.giveUpAfter().toMillis(); waited += properties.retryEvery().toMillis()) {
            var balance = balances(run.watched());
            if (balance.isPresent()) {
                return balance.get();
            }
            Thread.sleep(properties.retryEvery());
        }
        throw new NotReady("Pennywell didn't say what they have");
    }

    /** The run as it is now, with what the ledger says now; with what it said last, if it doesn't answer. */
    private CrowdRun look(Run run) {
        if (run.underWay() && looking.tryLock()) {                     // one look at a time is enough for all who watch
            try {
                balances(run.watched()).ifPresent(balance -> run.balanceIs(balance, false));
            } finally {
                looking.unlock();
            }
        }
        return run.view();
    }

    /** Every payment has its answer, so this is what the run moved, whatever the people do next. */
    private void lastLook(Run run) throws InterruptedException {
        looking.lockInterruptibly();                                    // an earlier look must not come in after it
        try {
            for (int tries = 0; tries < 3; tries++) {
                var balance = balances(run.watched());
                if (balance.isPresent()) {
                    run.balanceIs(balance.get(), true);
                    return;
                }
                Thread.sleep(properties.retryEvery());
            }
        } finally {
            looking.unlock();
        }
    }

    private Optional<Long> balances(List<String> handles) {
        long sum = 0;
        for (var handle : handles) {
            var balance = pennywell.balance(handle);
            if (balance.isEmpty()) {
                return Optional.empty();
            }
            sum += balance.get();
        }
        return Optional.of(sum);
    }

    private static List<String> watched(CrowdRun run) {
        return run.kind() == Kind.LUNCH_RUSH ? List.of(run.shop()) : run.people();
    }

    @PreDestroy
    void stop() {
        players.shutdownNow();
    }
}
