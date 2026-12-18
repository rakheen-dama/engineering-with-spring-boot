package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.Pennywell.Answer;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.Pennywell.Person;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * The rush's customers: {@code crowd-01} and so on. They open accounts and top them up as anybody would, the first time;
 * after that they are found again and used while they have enough left.
 */
@Component
class Customers {

    /** The run can't begin. The message is for whoever started it. */
    static final class NotReady extends RuntimeException {
        NotReady(String why) {
            super(why, null, false, false);
        }
    }

    private final Pennywell pennywell;
    private final OutsideProperties.Crowd crowd;

    Customers(Pennywell pennywell, OutsideProperties properties) {
        this.pennywell = pennywell;
        this.crowd = properties.crowd();
    }

    /** All of them, each with enough for a rush. So many at a time as {@code top-ups-at-once} says. */
    List<Person> ready(String runId) throws InterruptedException {
        var until = Instant.now().plus(crowd.giveUpAfter());
        var ready = new ArrayList<Future<Person>>();
        var workers = Executors.newFixedThreadPool(crowd.topUpsAtOnce(), Thread.ofVirtual().factory());
        try {
            for (int i = 1; i <= crowd.customers(); i++) {
                int number = i;
                ready.add(workers.submit(() -> ready(runId, "crowd-%02d".formatted(number), number, until)));
            }
            var people = new ArrayList<Person>();
            for (var one : ready) {
                people.add(one.get());
            }
            return people;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw new IllegalStateException(e.getCause());
        } finally {
            workers.shutdownNow();
        }
    }

    private Person ready(String runId, String handle, int number, Instant until) throws InterruptedException {
        var person = find(handle, until).orElse(null);
        if (person == null) {
            // Whatever this answers (opened, or taken because its first answer was lost), they are found now.
            untilAnswered(until, () -> pennywell.post(null, "/api/people", null,
                    Map.of("handle", handle, "name", "Crowd customer " + number, "kind", "person")));
            person = find(handle, until).orElseThrow(() -> new NotReady("a customer's account couldn't be opened"));
        }
        var user = person.userId();
        var wallet = expect(200, untilAnswered(until, () -> pennywell.get(user, "/api/wallet")), "look at their wallet");
        if (wallet.body().path("balance").asLong() < crowd.topUp() / 2) {
            topUp(user, runId + "-" + handle, until);
        }
        return person;
    }

    private void topUp(String user, String key, Instant until) throws InterruptedException {
        var linked = untilAnswered(until,
                () -> pennywell.post(user, "/api/payment-methods", null, Map.of("testToken", "test-card")));
        if (linked.status() != 200) {
            expect(201, linked, "link a card");
        }
        var body = Map.of("paymentMethodId", linked.body().path("id").asString(), "amount", crowd.topUp());
        var topUp = untilAnswered(until, () -> pennywell.post(user, "/api/top-ups", key, body));
        if (topUp.status() != 200) {
            expect(202, topUp, "top up");
        }
        var path = "/api/top-ups/" + topUp.body().path("id").asString();
        while (true) {
            switch (untilAnswered(until, () -> pennywell.get(user, path)).body().path("status").asString("")) {
                case "credited" -> {
                    return;
                }
                case "declined", "needs_person" -> throw new NotReady("a customer's top-up didn't go through");
                default -> pause(until);
            }
        }
    }

    private Optional<Person> find(String handle, Instant until) throws InterruptedException {
        return Pennywell.named(handle, expect(200, untilAnswered(until, () -> pennywell.people(handle)), "be looked up"));
    }

    private Answer untilAnswered(Instant until, Supplier<Answer> call) throws InterruptedException {
        while (true) {
            var answer = call.get();
            if (!answer.none()) {
                return answer;
            }
            pause(until);
        }
    }

    private void pause(Instant until) throws InterruptedException {
        if (Instant.now().plus(crowd.retryEvery()).isAfter(until)) {
            throw new NotReady("the customers weren't ready within " + crowd.giveUpAfter().toSeconds() + " s");
        }
        Thread.sleep(crowd.retryEvery());
    }

    private static Answer expect(int status, Answer answer, String what) {
        if (answer.status() != status) {
            throw new NotReady("a customer couldn't " + what + ": " + answer.status() + " " + answer.code());
        }
        return answer;
    }
}
