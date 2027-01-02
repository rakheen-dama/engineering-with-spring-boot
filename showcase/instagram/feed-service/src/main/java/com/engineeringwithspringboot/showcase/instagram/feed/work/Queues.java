package com.engineeringwithspringboot.showcase.instagram.feed.work;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.stores.StoreWatch;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;

/**
 * The queues (contracts/events.md). This service reads them, so it makes them, whichever role starts first: in the background, again every
 * 2 s until SQS answers. One that is there is kept with its messages, and gets these attributes.
 */
@Component
public class Queues implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Queues.class);
    private static final Duration LOOK_EVERY = Duration.ofSeconds(2);
    /** The most SQS takes: with pauses of 10 s, hours. An outage isn't a failure. */
    private static final int MOST_TRIES = 1_000;

    private final SqsClient sqs;
    private final FeedProperties.Queues names;
    private volatile Map<String, String> urls = Map.of();       // empty until all of them are there
    private volatile Thread maker;

    Queues(SqsClient sqs, FeedProperties properties) {
        this.sqs = sqs;
        this.names = properties.queues();
    }

    /** Whether they can be used. */
    public boolean there() {
        return !urls.isEmpty();
    }

    String url(String queue) {
        var url = urls.get(queue);
        if (url == null) {
            throw QueueDoesNotExistException.builder().message(queue + " isn't there yet").statusCode(400).build();
        }
        return url;
    }

    /** SQS says that one of them is gone: they are made again. */
    void gone() {
        urls = Map.of();
    }

    void send(String queue, String body, Duration delay, Map<String, String> attributes) {
        var values = new HashMap<String, MessageAttributeValue>();
        attributes.forEach((name, value) -> values.put(name, MessageAttributeValue.builder().dataType("String").stringValue(value).build()));
        sqs.sendMessage(b -> b.queueUrl(url(queue)).messageBody(body).delaySeconds(Math.toIntExact(delay.toSeconds())).messageAttributes(values));
    }

    @Override
    public void start() {
        maker = Thread.ofVirtual().name("queues").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                if (!there()) {
                    make();
                }
                try {
                    Thread.sleep(LOOK_EVERY);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    @Override
    public void stop() {
        var thread = maker;
        maker = null;
        thread.interrupt();
    }

    @Override
    public boolean isRunning() {
        return maker != null;
    }

    /** Before the workers, and stopped after them. */
    @Override
    public int getPhase() {
        return Workers.PHASE - 1;
    }

    private void make() {
        try {
            var dead = make(names.deadLetters(), Map.of(QueueAttributeName.VISIBILITY_TIMEOUT, seconds(names.visibility()),
                    QueueAttributeName.DELAY_SECONDS, "0", QueueAttributeName.MESSAGE_RETENTION_PERIOD, seconds(Duration.ofDays(14))));
            var address = sqs.getQueueAttributes(b -> b.queueUrl(dead).attributeNames(QueueAttributeName.QUEUE_ARN)).attributes()
                    .get(QueueAttributeName.QUEUE_ARN);
            var made = new HashMap<>(Map.of(names.deadLetters(), dead));
            made.put(names.fanout(), make(names.fanout(), attributes(address, Duration.ZERO)));
            made.put(names.chunks(), make(names.chunks(), attributes(address, Duration.ZERO)));
            // post-service's index follows its table a little later: a post whose fan-out didn't see the new follower yet must be there
            // when the backfill looks.
            made.put(names.follows(), make(names.follows(), attributes(address, Duration.ofSeconds(2))));
            urls = Map.copyOf(made);
            log.info("the queues are there");
        } catch (SdkException e) {
            if (!StoreWatch.away(e)) {                                  // StoreWatch has said the other
                log.error("the queues can't be made", e);
            }
        }
    }

    private Map<QueueAttributeName, String> attributes(String deadLetters, Duration delay) {
        return Map.of(QueueAttributeName.VISIBILITY_TIMEOUT, seconds(names.visibility()), QueueAttributeName.DELAY_SECONDS, seconds(delay),
                QueueAttributeName.MESSAGE_RETENTION_PERIOD, seconds(Duration.ofDays(4)),
                QueueAttributeName.REDRIVE_POLICY, "{\"deadLetterTargetArn\":\"" + deadLetters + "\",\"maxReceiveCount\":" + MOST_TRIES + "}");
    }

    /** To create one that is there with other attributes is refused, so it is looked up first. */
    private String make(String name, Map<QueueAttributeName, String> attributes) {
        try {
            var url = sqs.getQueueUrl(b -> b.queueName(name)).queueUrl();
            sqs.setQueueAttributes(b -> b.queueUrl(url).attributes(attributes));
            return url;
        } catch (QueueDoesNotExistException e) {
            return sqs.createQueue(b -> b.queueName(name).attributes(attributes)).queueUrl();
        }
    }

    private static String seconds(Duration time) {
        return Long.toString(time.toSeconds());
    }
}
