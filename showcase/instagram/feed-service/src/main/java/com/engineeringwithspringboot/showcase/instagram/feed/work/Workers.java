package com.engineeringwithspringboot.showcase.instagram.feed.work;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties.Role;
import com.engineeringwithspringboot.showcase.instagram.feed.stores.StoreWatch;
import com.engineeringwithspringboot.showcase.instagram.feed.stores.Stores;
import com.engineeringwithspringboot.showcase.instagram.feed.support.OutageLog;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;

/**
 * Four threads for each queue, each with one message at a time; none without the role {@code worker}. Each queue has its own, so the chunks of
 * a large fan-out never keep a small author's post waiting.
 */
@Component
class Workers implements SmartLifecycle {

    static final int PHASE = 0;

    private static final Logger log = LoggerFactory.getLogger(Workers.class);
    private static final int FOR_EACH_QUEUE = 4;
    private static final Duration AFTER_A_FAILURE = Duration.ofSeconds(1);

    private final SqsClient sqs;
    private final Queues queues;
    private final Deliveries deliveries;
    private final boolean working;
    private final FeedProperties.Queues settings;
    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean running;

    Workers(SqsClient sqs, Queues queues, Deliveries deliveries, FeedProperties properties) {
        this.sqs = sqs;
        this.queues = queues;
        this.deliveries = deliveries;
        this.working = properties.is(Role.WORKER);
        this.settings = properties.queues();
    }

    @Override
    public void start() {
        running = true;
        if (working) {
            for (var queue : List.of(settings.fanout(), settings.chunks(), settings.follows())) {
                var refusals = new OutageLog(log, "the queue " + queue);
                for (int i = 0; i < FOR_EACH_QUEUE; i++) {
                    threads.add(Thread.ofVirtual().name(queue + "-" + i).start(() -> work(queue, refusals)));
                }
            }
        }
    }

    private void work(String queue, OutageLog refusals) {
        while (running) {
            try {
                if (queues.there()) {
                    receive(queue).forEach(message -> deliveries.handle(queue, message));
                    refusals.answered();
                } else {
                    Thread.sleep(200);
                }
            } catch (QueueDoesNotExistException e) {
                queues.gone();
            } catch (SdkException e) {
                if (!StoreWatch.away(e)) {                          // StoreWatch has said the other
                    refusals.failed(e);
                }
                pause();
            } catch (RuntimeException | Error e) {                  // nobody would notice that a worker has ended
                log.error("{}: no messages", queue, e);
                pause();
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private List<Message> receive(String queue) {
        return sqs.receiveMessage(b -> b.queueUrl(queues.url(queue)).maxNumberOfMessages(1)
                .waitTimeSeconds(Math.toIntExact(settings.longPoll().toSeconds())).overrideConfiguration(Stores.longPoll(settings.longPoll()))
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT).messageAttributeNames("traceparent")).messages();
    }

    /**
     * Lets the polls end, and finishes the messages they bring: a poll that is left behind can still be given one, which then stays hidden
     * until its timeout.
     */
    @Override
    public void stop() {
        running = false;
        var until = Instant.now().plus(settings.longPoll()).plus(Duration.ofSeconds(20));
        try {
            for (var thread : threads) {
                if (!thread.join(Duration.between(Instant.now(), until).plusMillis(1))) {
                    log.warn("stopped with a message in hand, which will come back");
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        threads.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }

    private static void pause() {
        try {
            Thread.sleep(AFTER_A_FAILURE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
