package com.engineeringwithspringboot.topk.ingest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * ❌ Episode 11: each view is its own record, sent as soon as it is read. If a send fails halfway, the views before it
 * are on the topic and the player is told to send the request again: they are counted twice. If the 202 is lost, the
 * whole request is. Nothing on the record tells a resend from new views.
 */
final class IndependentSends implements ViewSender {

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final IngestProperties properties;
    private final List<SendHooks> hooks;

    IndependentSends(KafkaTemplate<String, String> kafka, JsonMapper json, IngestProperties properties,
                     List<SendHooks> hooks) {
        this.kafka = kafka;
        this.json = json;
        this.properties = properties;
        this.hooks = hooks;
    }

    @Override
    public void send(List<ViewEvent> views, String requestKey) {
        var deadline = new Deadline(properties.sendTimeout());
        var sends = new ArrayList<CompletableFuture<?>>(views.size());
        for (int i = 0; i < views.size(); i++) {
            deadline.check();
            var view = views.get(i);
            sends.add(kafka.send(new ProducerRecord<>(properties.topic(), properties.key().of(view),
                    json.writeValueAsString(view))));
            int index = i;
            hooks.forEach(h -> h.afterSend(index));
        }
        deadline.await(sends);
    }

    @Override
    public void warmUp() {
        kafka.partitionsFor(properties.topic());
    }
}
