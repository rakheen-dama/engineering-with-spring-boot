package com.engineeringwithspringboot.showcase.instagram.feed.work;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.stores.StoreWatch;
import com.engineeringwithspringboot.showcase.instagram.feed.stores.Tables;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Away;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Bounded;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Bounded.TooLong;
import com.engineeringwithspringboot.showcase.instagram.feed.support.TraceContexts;
import com.engineeringwithspringboot.showcase.instagram.feed.work.FollowChanges.StillChanging;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

/**
 * What becomes of a message (contracts/events.md). Done: deleted. Something is away, or went wrong: hidden for some seconds and tried again, for
 * hours. Nobody will ever be able to read it: to the dead letters at once. If this dies, the message comes back by itself.
 */
@Component
class Deliveries {

    private static final Logger log = LoggerFactory.getLogger(Deliveries.class);
    private static final Duration TO_END = Duration.ofSeconds(5);
    private static final Duration WHILE_THEY_PRESS = Duration.ofSeconds(2);

    private final SqsClient sqs;
    private final Queues queues;
    private final TraceContexts traces;
    private final FanOut fanOut;
    private final FollowChanges followChanges;
    private final Tables tables;
    private final FeedProperties.Queues settings;

    Deliveries(SqsClient sqs, Queues queues, TraceContexts traces, FanOut fanOut, FollowChanges followChanges, Tables tables,
               FeedProperties properties) {
        this.sqs = sqs;
        this.tables = tables;
        this.queues = queues;
        this.traces = traces;
        this.fanOut = fanOut;
        this.followChanges = followChanges;
        this.settings = properties.queues();
    }

    void handle(String queue, Message message) {
        int received = Integer.parseInt(message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT));
        var pause = attempt(queue, message, received);
        if (pause == null) {
            sqs.deleteMessage(b -> b.queueUrl(queues.url(queue)).receiptHandle(message.receiptHandle()));
        } else {
            sqs.changeMessageVisibility(b -> b.queueUrl(queues.url(queue)).receiptHandle(message.receiptHandle())
                    .visibilityTimeout(Math.toIntExact(pause.toSeconds())));
        }
    }

    /** Null: done with it. Else: how long to hide it before the next try. */
    private Duration attempt(String queue, Message message, int received) {
        try {
            work(queue, message, received > 1);
            return null;
        } catch (StillChanging e) {
            return WHILE_THEY_PRESS;
        } catch (TooLong e) {
            log.warn("a message in {} {}; trying again", queue, e.getMessage());
        } catch (RuntimeException | Error e) {                                 // an Error too: it may be this message's alone
            if (!(e instanceof Away) && !StoreWatch.away(e) && !tables.missing(e)) {      // those who noticed have said the other
                log.error("a message in {} failed; trying again", queue, e);
            }
        }
        return pause(received);
    }

    private void work(String queue, Message message, boolean again) {
        try {
            var work = read(queue, message.body(), again);
            var trace = message.messageAttributes().get("traceparent");
            Bounded.within(settings.handling(), TO_END, () -> {
                traces.continueTrace(trace == null ? null : trace.stringValue(), queue, work);
                return true;
            });
        } catch (Unreadable e) {
            queues.send(settings.deadLetters(), message.body(), Duration.ZERO, Map.of("queue", queue, "reason", e.reason()));
            log.error("a message in {} can't be read ({}) and went to {}", queue, e.reason(), settings.deadLetters());
        }
    }

    private Runnable read(String queue, String body, boolean again) throws Unreadable {
        if (queue.equals(settings.fanout())) {
            var post = Messages.newPost(body);
            return () -> fanOut.newPost(post);
        }
        if (queue.equals(settings.chunks())) {
            var chunk = Messages.chunk(body);
            return () -> fanOut.copy(chunk);
        }
        var change = Messages.followChange(body);
        return () -> followChanges.handle(change, again);
    }

    /** How long a message is hidden after its {@code received}th try: short at first, never longer than 10 s. */
    static Duration pause(int received) {
        return Duration.ofSeconds(switch (received) {
            case 1 -> 2;
            case 2 -> 4;
            case 3 -> 8;
            default -> 10;
        });
    }
}
