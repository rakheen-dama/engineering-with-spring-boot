package com.engineeringwithspringboot.webhooks.delivery.events;

import com.engineeringwithspringboot.webhooks.delivery.pipeline.Deliveries;
import com.engineeringwithspringboot.webhooks.delivery.pipeline.DeliveryPipeline;
import com.engineeringwithspringboot.webhooks.delivery.subscriptions.SubscriptionLookup;
import com.engineeringwithspringboot.webhooks.delivery.trace.TraceContexts;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fan-out: for each order event, the endpoints of that event's account subscribed to its type get one delivery
 * each. The offset is committed after the deliveries are recorded; a redelivered event finds them already there.
 */
@Component
class EventsListener {

    private final SubscriptionLookup lookup;
    private final Deliveries deliveries;
    private final DeliveryPipeline pipeline;
    private final TraceContexts traces;
    private final JsonMapper json;

    EventsListener(SubscriptionLookup lookup, Deliveries deliveries, DeliveryPipeline pipeline, TraceContexts traces,
                   JsonMapper json) {
        this.lookup = lookup;
        this.deliveries = deliveries;
        this.pipeline = pipeline;
        this.traces = traces;
        this.json = json;
    }

    @KafkaListener(topics = "${delivery.topics.orders}", groupId = "${delivery.groups.events}", concurrency = "3")
    void on(ConsumerRecord<String, String> record) {
        var event = IncomingEvent.parse(json, record.value());
        var endpoints = lookup.subscribers(event.accountId(), event.type());
        var created = deliveries.fanOut(event.id(), event.accountId(), event.type(), record.value(), endpoints,
                traces.current(), pipeline.claimsAtFanOut());
        pipeline.dispatch(created);
    }
}
