package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;

/**
 * The open question of each partition: "is everything counted that was in Kafka at this moment?" (contracts/counting.md, "The
 * mark"). A flush that reaches the end that Kafka named answers it, and its time becomes the mark. While a question is open
 * there is no new one, or the goal would move on for ever while loans come in.
 */
final class Marks {

    /** As far as the servers' clocks are assumed to agree: the time in a 202 is loan-ingest's. */
    static final Duration CLOCKS = Duration.ofMillis(250);

    private record Question(long end, Instant time) {
    }

    private final Map<Integer, Question> open = new HashMap<>();

    boolean isOpen(int partition) {
        return open.containsKey(partition);
    }

    /**
     * @param time taken <b>before</b> Kafka was asked for the end
     * @param end  with the records of open transactions: what is answered before {@code time} lies before it
     */
    void ask(int partition, Instant time, long end) {
        open.putIfAbsent(partition, new Question(end, time.minus(CLOCKS).truncatedTo(ChronoUnit.MILLIS)));
    }

    /** The new mark, once everything before {@code to} is counted; null if that says nothing new. */
    Instant answer(int partition, long to) {
        var question = open.get(partition);
        if (question == null || to < question.end()) {
            return null;
        }
        open.remove(partition);
        return question.time();
    }

    void forget() {
        open.clear();
    }
}
