package com.engineeringwithspringboot.showcase.instagram.feed.work;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.feed.support.FeedTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/** contracts/events.md, "The queues". */
class QueuesTest extends FeedTest {

    @Autowired
    FeedProperties properties;

    private Map<QueueAttributeName, String> attributes(String queue) {
        var url = sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
        return sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.ALL)).attributes();
    }

    private FeedProperties named(String prefix) {
        var q = properties.queues();
        return new FeedProperties(properties.roles(), properties.post(), properties.follow(), new FeedProperties.Queues(prefix + q.fanout(), prefix + q.chunks(),
                prefix + q.follows(), prefix + q.deadLetters(), q.visibility(), q.handling(), q.longPoll()));
    }

    private void asInTheContract(String prefix) {
        for (var queue : List.of("feed-fanout", "feed-fanout-chunks", "feed-follows")) {
            assertThat(attributes(prefix + queue)).as(queue).containsEntry(QueueAttributeName.VISIBILITY_TIMEOUT, "30")
                    .containsEntry(QueueAttributeName.DELAY_SECONDS, queue.equals("feed-follows") ? "2" : "0");
            assertThat(attributes(prefix + queue).get(QueueAttributeName.REDRIVE_POLICY)).contains("\"maxReceiveCount\":1000").contains(prefix + "feed-dead-letters");
        }
        assertThat(attributes(prefix + "feed-dead-letters")).containsEntry(QueueAttributeName.VISIBILITY_TIMEOUT, "30")
                .doesNotContainKey(QueueAttributeName.REDRIVE_POLICY);
    }

    @Test
    void newOnes() {
        asInTheContract("");
    }

    /** They live on a volume: the next version may want other attributes, and the messages stay. */
    @Test
    void oneThatIsThereIsKeptWithItsMessagesAndGetsTheseAttributes() {
        var url = sqs.createQueue(b -> b.queueName("old-feed-follows").attributes(Map.of(QueueAttributeName.VISIBILITY_TIMEOUT, "77", QueueAttributeName.DELAY_SECONDS, "0"))).queueUrl();
        sqs.sendMessage(b -> b.queueUrl(url).messageBody("waiting"));
        var queues = new Queues(sqs, named("old-"));
        queues.start();
        try {
            await().atMost(Duration.ofSeconds(10)).until(queues::there);
            asInTheContract("old-");
            assertThat(sqs.receiveMessage(b -> b.queueUrl(url)).messages()).extracting(m -> m.body()).containsExactly("waiting");
        } finally {
            queues.stop();
        }
    }

    @Test
    void theyAreMadeOnceSqsAnswersAndAgainIfTheyAreGone() {
        var away = new AtomicBoolean(true);
        var queues = new Queues(sqs, named("late-"));
        try (var calls = Calls.before(call -> call instanceof GetQueueUrlRequest ask && ask.queueName().startsWith("late-"), call -> {
            if (away.get()) {
                throw SdkClientException.create("nobody there (test)");
            }
        })) {
            queues.start();
            await().atMost(Duration.ofSeconds(10)).until(() -> calls.seen().size() >= 2);
            assertThat(queues.there()).isFalse();
            away.set(false);
            await().atMost(Duration.ofSeconds(10)).until(queues::there);

            sqs.deleteQueue(b -> b.queueUrl(queues.url("late-feed-fanout")));
            queues.gone();
            await().atMost(Duration.ofSeconds(10)).until(queues::there);
            asInTheContract("late-");
        } finally {
            queues.stop();
        }
    }
}
