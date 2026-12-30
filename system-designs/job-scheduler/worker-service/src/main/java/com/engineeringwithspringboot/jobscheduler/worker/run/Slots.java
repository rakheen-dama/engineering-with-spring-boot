package com.engineeringwithspringboot.jobscheduler.worker.run;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import tools.jackson.databind.json.JsonMapper;

/**
 * The threads that do the runs, one at a time each (episode 12). A slot takes a run only when it is free, so what
 * waits, waits in the queue, where any other worker can get it.
 */
@Component
class Slots implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Slots.class);
    private static final Duration LAST_RUNS = Duration.ofSeconds(10);

    private final SqsClient sqs;
    private final Queues queues;
    private final RunHandler handler;
    private final JsonMapper json;
    private final WorkerProperties properties;
    private final List<Thread> slots = new ArrayList<>();
    private volatile boolean running;

    Slots(SqsClient sqs, Queues queues, RunHandler handler, JsonMapper json, WorkerProperties properties) {
        this.sqs = sqs;
        this.queues = queues;
        this.handler = handler;
        this.json = json;
        this.properties = properties;
    }

    @Override
    public void start() {
        running = true;
        switch (properties.queues()) {
            case BY_CLASS -> {
                open("fast", properties.fastSlots(), List.of(queues.fast));
                open("slow", properties.slowSlots(), List.of(queues.slow));
            }
            // ❌ As many slots, and any of them does anything: enough slow runs, and all of them are taken.
            case SHARED -> open("any", properties.fastSlots() + properties.slowSlots(),
                    List.of(queues.fast, queues.slow));
        }
    }

    private void open(String name, int count, List<String> from) {
        for (int i = 0; i < count; i++) {
            slots.add(Thread.ofPlatform().daemon().name(name + "-" + i).start(() -> run(from)));
        }
    }

    private void run(List<String> from) {
        var wait = from.size() == 1 ? properties.longPoll() : Duration.ofSeconds(1);      // two queues: take turns
        while (running) {
            for (var url : from) {
                try {
                    receive(url, wait);
                } catch (RuntimeException e) {
                    if (running) {
                        log.warn("no run: {}", e.toString());
                        pause();
                    }
                } catch (Error death) {
                    log.warn("a worker died (test): {}", death.getMessage());
                }
            }
        }
    }

    private void receive(String url, Duration wait) {
        var messages = sqs.receiveMessage(b -> b.queueUrl(url).maxNumberOfMessages(1)
                .waitTimeSeconds((int) wait.toSeconds()).messageAttributeNames("traceparent")
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)).messages();
        for (var message : messages) {
            int attempt = Integer.parseInt(
                    message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT));
            handler.handle(new Received(sqs, url, message, json.readValue(message.body(), RunMessage.class), attempt));
        }
    }

    /** Lets the polls end and short runs finish. A long run comes back to another worker, after its visibility. */
    @Override
    public void stop() {
        running = false;
        var deadline = Instant.now().plus(properties.longPoll()).plus(LAST_RUNS);
        try {
            for (var slot : slots) {
                if (!slot.join(Duration.between(Instant.now(), deadline).plusMillis(1))) {
                    log.warn("stopped with a run under way, which will come back");
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        slots.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private static void pause() {
        try {
            Thread.sleep(1_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
