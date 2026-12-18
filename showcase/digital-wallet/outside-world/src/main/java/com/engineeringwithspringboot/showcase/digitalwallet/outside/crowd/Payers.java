package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.Pennywell.Answer;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.Pennywell.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.Run.Outcome;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Plays the payments of a run. Each has a key of its own, and is sent again with that key until it has an answer: no
 * answer means that nobody knows whether the money moved, and with the same key it can't move twice.
 */
@Component
class Payers {

    private static final long CENT = 1;
    private static final long ONE = 100;

    private final Pennywell pennywell;
    private final OutsideProperties.Crowd crowd;

    Payers(Pennywell pennywell, OutsideProperties properties) {
        this.pennywell = pennywell;
        this.crowd = properties.crowd();
    }

    /** Everybody pays the shop a cent, and again as soon as they have an answer, until the time is up. */
    void rush(Run run, List<Person> customers) throws InterruptedException {
        var until = Instant.now().plus(crowd.rushFor());
        atOnce(run, customers.size(), crowd.rushFor().toMillis(), customer -> {
            var payer = customers.get(customer);
            for (int n = 1; Instant.now().isBefore(until); n++) {
                var outcome = pay(run, payer, run.shop, CENT, run.id + "-" + payer.handle() + "-" + n);
                if (outcome != Outcome.PAID && outcome != Outcome.PAID_BEFORE) {
                    return;                                              // nothing left, or something is wrong
                }
            }
        });
    }

    /** The two pay each other, one payment there and one back in turn, so many at a time. */
    void backAndForth(Run run, Person one, Person other) throws InterruptedException {
        var next = new AtomicInteger();
        int all = 2 * crowd.backAndForthTimes();
        atOnce(run, crowd.backAndForthAtOnce(), 0, _ -> {
            for (int n = next.getAndIncrement(); n < all; n = next.getAndIncrement()) {
                var there = n % 2 == 0;
                var outcome = pay(run, there ? one : other, there ? other.handle() : one.handle(), ONE,
                        run.id + "-" + (n + 1));
                if (outcome == Outcome.GIVEN_UP) {
                    break;                                               // the next would wait as long for nothing
                }
            }
            run.finishing();
        });
    }

    private Outcome pay(Run run, Person payer, String to, long amount, String key) throws InterruptedException {
        var trace = pennywell.trace();
        var until = Instant.now().plus(crowd.giveUpAfter());
        run.started();
        var answer = pennywell.pay(payer.userId(), to, amount, key, trace);
        while (answer.none() && Instant.now().plus(crowd.retryEvery()).isBefore(until)) {
            Thread.sleep(crowd.retryEvery());
            run.sentAgain();
            answer = pennywell.pay(payer.userId(), to, amount, key, trace);
        }
        var outcome = outcome(answer);
        run.told(outcome, amount);
        return outcome;
    }

    private static Outcome outcome(Answer answer) {
        return switch (answer.status()) {
            case 0 -> Outcome.GIVEN_UP;
            case 201 -> Outcome.PAID;
            case 200 -> Outcome.PAID_BEFORE;
            case 422 -> answer.code().equals("insufficient-funds") ? Outcome.REFUSED : Outcome.FAILED;
            default -> Outcome.FAILED;
        };
    }

    private interface Payer {
        void pay(int number) throws InterruptedException;
    }

    /** Returns when all of them are finished. After {@code millis} (0: never) the run is only finishing. */
    private void atOnce(Run run, int count, long millis, Payer payer) throws InterruptedException {
        var payers = Executors.newVirtualThreadPerTaskExecutor();
        try {
            var all = new ArrayList<Future<?>>();
            for (int i = 0; i < count; i++) {
                int number = i;
                all.add(payers.submit(() -> {
                    payer.pay(number);
                    return null;
                }));
            }
            payers.shutdown();
            if (millis > 0) {
                payers.awaitTermination(millis, TimeUnit.MILLISECONDS);
                run.finishing();
            }
            for (var one : all) {
                one.get();
            }
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } finally {
            payers.shutdownNow();
        }
    }
}
