package com.engineeringwithspringboot.newsfeed.feed.fanout;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * feed-service reads these queues, so it makes them: new posts, chunks of large fan-outs, new follows, and one for the
 * messages that failed too often.
 */
@Component
class Queues {

    final String fanout;
    final String chunks;
    final String follows;

    Queues(SqsClient sqs, FeedProperties properties) {
        var q = properties.queues();
        var dead = sqs.createQueue(b -> b.queueName(q.deadLetters())).queueUrl();
        var arn = sqs.getQueueAttributes(b -> b.queueUrl(dead).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes().get(QueueAttributeName.QUEUE_ARN);
        var attributes = Map.of(
                QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(q.visibility().toSeconds()),
                QueueAttributeName.REDRIVE_POLICY,
                "{\"deadLetterTargetArn\":\"" + arn + "\",\"maxReceiveCount\":" + q.attempts() + "}");
        this.fanout = create(sqs, q.fanout(), attributes);
        this.chunks = create(sqs, q.chunks(), attributes);
        // Indexes follow their table with a delay. A post whose fan-out didn't see the new follower yet must be in the
        // author's index by the time the backfill looks there, so the backfill waits a little (README, episode 8).
        var delayed = new HashMap<>(attributes);
        delayed.put(QueueAttributeName.DELAY_SECONDS, String.valueOf(q.followDelay().toSeconds()));
        this.follows = create(sqs, q.follows(), delayed);
    }

    private static String create(SqsClient sqs, String name, Map<QueueAttributeName, String> attributes) {
        return sqs.createQueue(b -> b.queueName(name).attributes(attributes)).queueUrl();
    }
}
