package com.engineeringwithspringboot.newsfeed.feed.fanout;

import com.engineeringwithspringboot.newsfeed.feed.trace.TraceContexts;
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
 * Threads that take messages off one queue, one at a time each. A message is deleted once its work is done. Until then
 * it is only hidden, for the visibility timeout: if the worker fails or dies, it appears again and somebody else takes
 * it. So every message is handled at least once, and the handlers have to bear a second time.
 */
class QueueListener implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(QueueListener.class);
    private static final Duration MOST_FOR_A_MESSAGE = Duration.ofSeconds(10);

    private final SqsClient sqs;
    private final TraceContexts traces;
    private final String name;
    private final String queueUrl;
    private final int threads;
    private final Duration longPoll;
    private final Consumer<String> handler;
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean running;

    QueueListener(SqsClient sqs, TraceContexts traces, String name, String queueUrl, int threads, Duration longPoll,
                  Consumer<String> handler) {
        this.sqs = sqs;
        this.traces = traces;
        this.name = name;
        this.queueUrl = queueUrl;
        this.threads = threads;
        this.longPoll = longPoll;
        this.handler = handler;
    }

    @Override
    public void start() {
        running = true;
        for (int i = 0; i < threads; i++) {
            workers.add(Thread.ofPlatform().daemon().name(name + "-" + i).start(this::run));
        }
    }

    /**
     * Lets the polls end and finishes the messages they bring. A poll that is simply left behind can still be given a
     * message, which then stays hidden until its timeout: posts would be late after every deploy.
     */
    @Override
    public void stop() {
        running = false;
        var deadline = Instant.now().plus(longPoll).plus(MOST_FOR_A_MESSAGE);
        try {
            for (var worker : workers) {
                if (!worker.join(Duration.between(Instant.now(), deadline).plusMillis(1))) {
                    log.warn("{}: stopped with a message in hand, which will come back", name);
                    break;
                }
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
        while (running) {
            try {
                sqs.receiveMessage(b -> b.queueUrl(queueUrl).maxNumberOfMessages(1)
                                .waitTimeSeconds((int) longPoll.toSeconds()).messageAttributeNames("traceparent"))
                        .messages().forEach(this::handle);
            } catch (RuntimeException e) {
                if (running) {
                    log.warn("{}: no messages: {}", name, e.toString());
                    pause();
                }
            }
        }
    }

    private void handle(Message message) {
        var trace = message.messageAttributes().get("traceparent");
        try {
            traces.continueTrace(trace == null ? null : trace.stringValue(), name, () -> handler.accept(message.body()));
            sqs.deleteMessage(b -> b.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
        } catch (RuntimeException e) {
            log.warn("{}: a message failed and will come back: {}", name, e.toString());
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
