package com.engineeringwithspringboot.scalingwrites.queue;

import com.engineeringwithspringboot.scalingwrites.batch.CounterDeltas;
import com.engineeringwithspringboot.scalingwrites.batch.CounterDeltas.SlotKey;
import com.engineeringwithspringboot.scalingwrites.batch.CounterWriter;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementEvent;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 3: drains {@link Topics#QUEUED} one event at a time: one transaction, one row write
 * per event, like episode 2. Kafka offsets are committed after each record (at-least-once): a
 * crash between the commit and the offset commit replays one event. Episode 4 closes that too.
 */
@Component
class QueuedWriter {

    private final CounterWriter writer;
    private final TransactionTemplate tx;

    QueuedWriter(CounterWriter writer, TransactionTemplate tx) {
        this.writer = writer;
        this.tx = tx;
    }

    @KafkaListener(id = "queued-writer", topics = Topics.QUEUED, concurrency = "3")
    void onEvent(String value) {
        var event = EngagementEvent.decode(value);
        var one = new CounterDeltas();
        switch (event.type()) {
            case LIKE -> one.like(event.postId(), SlotKey.NO_SLOT, 1);
            case VIEW -> one.view(event.postId(), 1);
        }
        tx.executeWithoutResult(_ -> writer.apply(one));
    }
}
