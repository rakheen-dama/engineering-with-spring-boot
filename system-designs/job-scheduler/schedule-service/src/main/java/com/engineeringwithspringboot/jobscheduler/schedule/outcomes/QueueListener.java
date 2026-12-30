package com.engineeringwithspringboot.jobscheduler.schedule.outcomes;

import com.engineeringwithspringboot.jobscheduler.schedule.trace.TraceContexts;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * Threads that take messages off one queue and delete each once its work is done. If that fails, the message appears
 * again after the queue's visibility timeout.
 */
class QueueListener implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(QueueListener.class);

    private final SqsClient sqs;
    private final TraceContexts traces;
    private final String queue;
    private final int threads;
    private final Duration longPoll;
    private final Consumer<String> handler;
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean running;

    QueueListener(SqsClient sqs, TraceContexts traces, String queue, int threads, Duration longPoll,
                  Consumer<String> handler) {
        this.sqs = sqs;
        this.traces = traces;
        this.queue = queue;
        this.threads = threads;
        this.longPoll = longPoll;
        this.handler = handler;
    }

    @Override
    public void start() {
        running = true;
        for (int i = 0; i < threads; i++) {
            workers.add(Thread.ofPlatform().daemon().name(queue + "-" + i).start(this::run));
        }
    }

    @Override
    public void stop() {
        running = false;
        var deadline = Instant.now().plus(longPoll).plusSeconds(5);
        try {
            for (var worker : workers) {
                worker.join(Duration.between(Instant.now(), deadline).plusMillis(1));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        workers.clear();
    }

    /** Spring stops its beans one after another; the listeners wait for their polls at the same time. */
    @Override
    public void stop(Runnable stopped) {
        Thread.ofVirtual().start(() -> {
            stop();
            stopped.run();
        });
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void run() {
        String url = null;
        while (running) {
            try {
                if (url == null) {
                    url = sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();     // its reader may not be up yet
                }
                var from = url;
                sqs.receiveMessage(b -> b.queueUrl(from).maxNumberOfMessages(10)
                                .waitTimeSeconds((int) longPoll.toSeconds()).messageAttributeNames("traceparent"))
                        .messages().forEach(message -> handle(from, message));
            } catch (RuntimeException e) {
                if (running) {
                    log.warn("{}: no messages: {}", queue, e.toString());
                    pause();
                }
            }
        }
    }

    private void handle(String url, Message message) {
        var trace = message.messageAttributes().get("traceparent");
        try {
            traces.continueTrace(trace == null ? null : trace.stringValue(), queue, () -> handler.accept(message.body()));
            sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(message.receiptHandle()));
        } catch (RuntimeException e) {
            log.warn("{}: a message failed and will come back: {}", queue, e.toString());
        }
    }

    private static void pause() {
        try {
            Thread.sleep(1_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
