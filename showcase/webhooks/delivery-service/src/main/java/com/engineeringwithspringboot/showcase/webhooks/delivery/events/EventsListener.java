package com.engineeringwithspringboot.showcase.webhooks.delivery.events;

import com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline.Deliveries;
import com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline.Workers;
import com.engineeringwithspringboot.showcase.webhooks.delivery.subscriptions.Replica;
import com.engineeringwithspringboot.showcase.webhooks.delivery.trace.TraceContexts;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fan-out: for each order event, the endpoints of that event's account subscribed to its type get one delivery
 * each, read from this service's own copy of the endpoints (lesson episode 3), and the workers make the attempts
 * (episode 4): this consumer never waits on a merchant's server. The offset is committed after the deliveries are
 * recorded; a redelivered event finds them already there.
 */
@Component
class EventsListener {

    private final Replica replica;
    private final Deliveries deliveries;
    private final Workers workers;
    private final TraceContexts traces;
    private final JsonMapper json;

    EventsListener(Replica replica, Deliveries deliveries, Workers workers, TraceContexts traces, JsonMapper json) {
        this.replica = replica;
        this.deliveries = deliveries;
        this.workers = workers;
        this.traces = traces;
        this.json = json;
    }

    @KafkaListener(topics = "${delivery.topics.orders}", groupId = "${delivery.groups.events}", concurrency = "3")
    void on(ConsumerRecord<String, String> record) {
        var event = IncomingEvent.parse(json, record.value());
        var endpoints = replica.subscribers(event.accountId(), event.type());
        var created = deliveries.fanOut(event, record.value(), endpoints, traces.current());
        if (created > 0) {
            workers.wake();
        }
    }
}
