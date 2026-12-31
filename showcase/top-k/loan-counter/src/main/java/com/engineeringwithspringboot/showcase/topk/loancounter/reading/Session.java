package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Flush;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.FlushWriter;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Position;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Starts;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Step;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.InvalidOffsetException;
import org.apache.kafka.common.IsolationLevel;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.RetriableException;
import org.springframework.stereotype.Component;

/**
 * Reads with one Kafka client, for as long as that is of use (contracts/counting.md, "Reading"). A second's loans are summed in
 * memory, then written, shard by shard; each flush begins where the one before ended.
 * <p>
 * Whatever goes wrong, there is one way on: forget everything in memory, stand still, and once a second look into the shards
 * again for where to go on. Only what is in a shard counts as done, so nothing is lost by it and nothing counts twice.
 */
final class Session implements ConsumerRebalanceListener {

    private static final Duration POLL = Duration.ofMillis(100);
    private static final long A_SECOND = Duration.ofSeconds(1).toNanos();
    private static final int MOST_RECORDS = 50_000;

    /** What a session works with. */
    @Component
    record Tools(CounterProperties properties, Shards shards, LoansTopic topic, Topics topics, LoanRecords records, NetworkTime time,
                 InstantSource clock, FlushWriter writer, Starts starts) {
    }

    /** What the session tells about itself; every call is made from the reading thread. */
    interface Listener {

        /** Another round, whatever came of it. */
        void round();

        void goesOn();

        void standsStill(RuntimeException why);

        /** The topic isn't as it must be; null: it is. */
        void cannotCount(String why);
    }

    /** The topic was deleted and made again while it was read. */
    private static final class AnotherTopic extends RuntimeException {
        AnotherTopic() {
            super("the topic was made anew");
        }
    }

    private final Tools tools;
    private final Consumer<String, String> consumer;
    private final Listener listener;
    private final Second second;
    private final Marks marks = new Marks();
    /** Where each partition stood after its last flush. */
    private final Map<Integer, Long> flushed = new HashMap<>();
    /** The topic that is being read. */
    private String topicId;
    /**
     * Nothing in memory may be written, and where to go on has to be looked up. True from the first moment of every step that
     * changes what is in memory until it is done: if one breaks off, by whatever, nobody vouches for what it leaves behind, and
     * a flush can still come (closing the client hands the partitions over).
     */
    private boolean still = true;
    private long nextLook = System.nanoTime();
    private long nextFlush;

    Session(Tools tools, Consumer<String, String> consumer, Listener listener) {
        this.tools = tools;
        this.consumer = consumer;
        this.listener = listener;
        this.second = new Second(tools.records(), tools.time());
    }

    /** Until {@code stopped}, or until the client is of no more use. A clean end writes what is in memory. */
    void run(java.util.function.BooleanSupplier stopped) {
        try {
            read(stopped);
            if (!still) {
                flush();
            }
        } finally {
            still = true;                                          // also after a poll that broke off: its records may be lost
        }
    }

    private void read(java.util.function.BooleanSupplier stopped) {
        consumer.subscribe(List.of(tools.properties().topics().loans()), this);
        while (!stopped.getAsBoolean()) {
            listener.round();
            var polled = poll();
            try {
                if (still) {                                       // what was polled is behind a place that isn't known yet
                    if (System.nanoTime() - nextLook >= 0) {
                        nextLook = System.nanoTime() + A_SECOND;
                        goOn();
                    }
                    continue;
                }
                add(polled);
                if (System.nanoTime() - nextFlush >= 0 || second.records() >= MOST_RECORDS) {
                    flush();
                    ask();
                }
            } catch (RuntimeException e) {
                standStill(e);
            }
        }
    }

    private void add(ConsumerRecords<String, String> polled) {
        still = true;
        second.add(polled);
        still = false;
    }

    private ConsumerRecords<String, String> poll() {
        try {
            return consumer.poll(POLL);
        } catch (InvalidOffsetException | RetriableException e) {
            standStill(e);                                         // Kafka has no longer what comes next, for example
            return ConsumerRecords.empty();
        }
    }

    // ---------------------------------------------------------------- the flush

    /** One write per shard, for every partition: also without loans, since position and mark move. */
    private void flush() {
        still = true;                                              // a part of the shards may be written, and the rest not
        // The topic is asked for after the last poll: is it still the one, then all that was read came from it. A new one is read
        // from its start, and what had been counted of it before under the old one's name would count twice.
        if (!tools.topic().describe().id().equals(topicId)) {
            throw new AnotherTopic();
        }
        var parts = new LinkedHashMap<Shard, List<Integer>>();
        flushed.keySet().stream().sorted().forEach(partition ->
                parts.computeIfAbsent(tools.shards().of(partition), shard -> new ArrayList<>()).add(partition));
        parts.forEach((shard, partitions) -> {
            var steps = new ArrayList<Step>();
            for (int partition : partitions) {
                long to = consumer.position(partition(partition), LoansTopic.PATIENCE);
                steps.add(new Step(partition, topicId, flushed.get(partition), to, marks.answer(partition, to)));
            }
            tools.writer().write(shard, new Flush(steps, second.copies(partitions), second.unreadable(partitions)));
            steps.forEach(step -> flushed.put(step.partition(), step.to()));
        });
        second.forget();
        nextFlush = System.nanoTime() + tools.properties().sumFor().toNanos();
        still = false;
    }

    /** For the marks: first the time, then the end that includes open transactions. Never the consumer's own idea of the end. */
    private void ask() {
        var without = flushed.keySet().stream().filter(partition -> !marks.isOpen(partition)).toList();
        if (!without.isEmpty()) {
            var now = tools.clock().instant();
            tools.topic().ends(without, IsolationLevel.READ_UNCOMMITTED).forEach((partition, end) -> marks.ask(partition, now, end));
        }
    }

    // ---------------------------------------------------------------- standing still, and going on

    private void standStill(RuntimeException why) {
        forget();
        nextLook = System.nanoTime() + A_SECOND;
        listener.standsStill(why);
    }

    private void forget() {
        still = true;
        second.forget();
        marks.forget();
        flushed.clear();
        consumer.pause(consumer.assignment());
    }

    /** The shards first, then Kafka: asked the other way round, what somebody else counts meanwhile would look like a loss. */
    private void goOn() {
        tools.topics().declare();
        var described = tools.topic().describe();
        int expected = tools.properties().topics().partitions();
        if (described.partitions() != expected) {
            listener.cannotCount("the topic " + tools.properties().topics().loans() + " has " + described.partitions() + " partitions, not " + expected);
            return;
        }
        listener.cannotCount(null);
        var assigned = consumer.assignment().stream().map(TopicPartition::partition).sorted().toList();
        var stored = stored(assigned);
        var earliest = tools.topic().earliest(assigned);
        var ends = tools.topic().ends(assigned, IsolationLevel.READ_UNCOMMITTED);
        if (!tools.topic().describe().equals(described)) {
            throw new AnotherTopic();                              // the offsets may be the old one's
        }
        var from = new HashMap<Integer, Long>();
        for (int partition : assigned) {
            from.put(partition, tools.starts().goOn(tools.shards().of(partition), partition, stored.get(partition), described.id(),
                    earliest.get(partition), ends.get(partition)));
        }
        from.forEach((partition, offset) -> consumer.seek(partition(partition), offset));
        flushed.putAll(from);
        topicId = described.id();
        consumer.resume(consumer.assignment());
        nextFlush = System.nanoTime() + tools.properties().sumFor().toNanos();
        still = false;
        listener.goesOn();
    }

    private Map<Integer, Position> stored(Collection<Integer> partitions) {
        var stored = new HashMap<Integer, Position>();
        partitions.stream().map(tools.shards()::of).distinct()
                .forEach(shard -> Position.all(shard.db()).forEach(position -> stored.put(position.partition(), position)));
        return stored;
    }

    private TopicPartition partition(int number) {
        return new TopicPartition(tools.properties().topics().loans(), number);
    }

    // ---------------------------------------------------------------- partitions come and go, inside poll()

    /** Handed over in good order: what is in memory is written before anybody else begins. */
    @Override
    public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
        if (!still) {
            try {
                flush();
            } catch (RuntimeException e) {
                standStill(e);
                return;
            }
        }
        forget();
    }

    /** Thrown out of the group: somebody else may be counting them already. */
    @Override
    public void onPartitionsLost(Collection<TopicPartition> partitions) {
        forget();
    }

    @Override
    public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
        forget();
        partitions.forEach(partition -> consumer.seek(partition, 0));   // any place will do while it is paused; without one, poll() fails
        nextLook = System.nanoTime();
    }
}
