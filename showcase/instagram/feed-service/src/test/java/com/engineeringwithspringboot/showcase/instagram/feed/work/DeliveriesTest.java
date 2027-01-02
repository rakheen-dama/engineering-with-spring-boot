package com.engineeringwithspringboot.showcase.instagram.feed.work;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.feed.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Containers;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.feed.support.FeedTest;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Gate;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Stores;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemRequest;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/** contracts/events.md, "What becomes of a message", with the real workers and real queues. */
@ExtendWith(OutputCaptureExtension.class)
class DeliveriesTest extends FeedTest {

    private static final List<String> QUEUES = List.of("feed-fanout", "feed-fanout-chunks", "feed-follows");

    @BeforeEach
    void emptyTheDeadLetters() {
        deadLetters();
    }

    /** Takes them out. */
    private List<Message> deadLetters() {
        var url = url("feed-dead-letters");
        var all = new ArrayList<Message>();
        for (List<Message> some; !(some = sqs.receiveMessage(b -> b.queueUrl(url).maxNumberOfMessages(10).messageAttributeNames("All")).messages()).isEmpty(); ) {
            all.addAll(some);
            some.forEach(m -> sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(m.receiptHandle())));
        }
        return all;
    }

    private String url(String queue) {
        return sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
    }

    private int left(String queue) {
        return sqs.getQueueAttributes(b -> b.queueUrl(url(queue)).attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE)).attributes().values().stream().mapToInt(Integer::parseInt).sum();
    }

    /**
     * Gap 5. An outage that takes more tries than the ten that used to be the end of a message. The pauses are the contract's, and the test
     * then ends each of them at once.
     */
    @Test
    void anOutageOfManyTriesLosesNothing(CapturedOutput output) {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var post = post(ben, 1);
        await("an outage of another test is over").during(Duration.ofSeconds(11)).atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(500))
                .until(this::followServiceIsAsked);
        eventually("nothing under way but this test's message", () -> left("feed-fanout"), 0);
        int before = output.getAll().length();
        NEIGHBOURS.followService.refuse(503);
        int asked = NEIGHBOURS.asked("GET /internal/people/" + ben).size();
        try (var hidden = Calls.after(call -> call instanceof ChangeMessageVisibilityRequest hide && hide.visibilityTimeout() > 0, call -> {
            var hide = (ChangeMessageVisibilityRequest) call;
            sqs.changeMessageVisibility(b -> b.queueUrl(hide.queueUrl()).receiptHandle(hide.receiptHandle()).visibilityTimeout(0));
        })) {
            send("feed-fanout", postCreated(post));
            await().atMost(Duration.ofSeconds(40)).until(() -> NEIGHBOURS.asked("GET /internal/people/" + ben).size() >= asked + 30);
            assertThat(stored(ana)).isEmpty();
            assertThat(deadLetters()).isEmpty();
            var pauses = hidden.seen().stream().map(call -> ((ChangeMessageVisibilityRequest) call).visibilityTimeout()).toList();
            for (var c : Contracts.json("vectors/retries.json").get("cases")) {
                if (c.get("received").asInt() <= pauses.size()) {
                    assertThat(pauses.get(c.get("received").asInt() - 1)).as("after try " + c.get("received")).isEqualTo(c.get("hiddenSeconds").asInt());
                }
            }
            NEIGHBOURS.followService.well();
            eventually("copied after the outage", () -> stored(ana), ids(post));
        }
        eventually("nothing left", () -> left("feed-fanout"), 0);
        assertThat(deadLetters()).isEmpty();
        await("back, after a while without a failure").atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(500))
                .until(() -> followServiceIsAsked() && output.getAll().substring(before).contains("follow-service is back"));
        assertThat(output.getAll().substring(before).split("follow-service isn't answering", -1)).as("one line, not one for each try").hasSize(2);
        assertThat(output.getAll().substring(before).split("follow-service is back", -1)).hasSize(2);
        assertThat(output.getAll()).doesNotContain("ERROR");
    }

    /** By a fan-out that copies nothing. */
    private boolean followServiceIsAsked() {
        send("feed-fanout", postCreated(post(somebody("nobody-follows"), 1)));
        return true;
    }

    @Test
    void everyPauseIsTheContracts() {
        for (var c : Contracts.json("vectors/retries.json").get("cases")) {
            assertThat(Deliveries.pause(c.get("received").asInt())).isEqualTo(Duration.ofSeconds(c.get("hiddenSeconds").asInt()));
        }
    }

    @Test
    void whatCantBeReadGoesToTheDeadLettersAtOnce(CapturedOutput output) {
        var secret = "nobody-may-read-this";
        var bodies = Map.of(
                "feed-fanout", List.of("{\"postId\": " + secret, "{\"authorId\": \"" + secret + "\"}"),
                "feed-fanout-chunks", List.of("", "{\"postId\": \"" + secret + "\"}"),
                "feed-follows", List.of(secret, "{\"type\": \"blocked\", \"followerId\": \"ana\", \"authorId\": \"" + secret + "\"}"));
        bodies.forEach((queue, some) -> some.stream().filter(body -> !body.isEmpty()).forEach(body -> send(queue, body)));
        var dead = new ArrayList<Message>();
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            dead.addAll(deadLetters());
            return dead.size() == 5;
        });
        assertThat(dead).allSatisfy(message -> {
            var queue = message.messageAttributes().get("queue").stringValue();
            assertThat(bodies.get(queue)).contains(message.body());
            assertThat(message.messageAttributes().get("reason").stringValue())
                    .isEqualTo(message.body().equals(bodies.get(queue).get(0)) ? "not-json" : "not-the-schema");
        });
        QUEUES.forEach(queue -> eventually(queue, () -> left(queue), 0));
        assertThat(output.getAll().lines().filter(line -> line.contains("ERROR"))).hasSize(5);
        assertThat(output.getAll()).doesNotContain(secret);
    }

    /** Deleted only once it is safe over there. */
    @Test
    void aDeadLetterThatCantBeSentIsntLost() {
        var once = new AtomicBoolean();
        try (var failing = Calls.before(call -> call instanceof SendMessageRequest message && message.queueUrl().endsWith("feed-dead-letters"), call -> {
            if (once.compareAndSet(false, true)) {
                throw SdkClientException.create("gone (test)");
            }
        })) {
            send("feed-fanout", "not json");
            var dead = new ArrayList<Message>();
            await().atMost(Duration.ofSeconds(20)).until(() -> dead.addAll(deadLetters()) || !dead.isEmpty());
            assertThat(failing.seen()).hasSize(2);
            assertThat(dead).hasSize(1);
        }
    }

    /** It may be our bug, and the next version can handle it. */
    @Test
    void whatGoesWrongOtherwiseIsTriedAgainWithAnErrorInTheLog(CapturedOutput output) {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var post = post(ben, 1);
        var once = new AtomicBoolean();
        try (var _ = Calls.before(call -> call instanceof BatchWriteItemRequest && call.toString().contains(ana), call -> {       // the worker's alone
            if (once.compareAndSet(false, true)) {
                throw new IllegalStateException("a bug (test)");
            }
        })) {
            send("feed-fanout", postCreated(post));
            eventually("the second try", () -> stored(ana), ids(post));
        }
        assertThat(output.getAll().lines().filter(line -> line.contains("ERROR"))).hasSize(1);
        assertThat(deadLetters()).isEmpty();
    }

    /** 400 isn't an outage, but the next version may ask better: the message stays. */
    @Test
    void whatANeighbourDoesntUnderstandIsTriedAgainToo(CapturedOutput output) {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var post = post(ben, 1);
        NEIGHBOURS.followService.refuse(400, "GET /internal/people/" + ben + "/followers.*");
        send("feed-fanout", postCreated(post));
        await().atMost(Duration.ofSeconds(20)).until(() -> output.getAll().contains("follow-service answered 400"));
        NEIGHBOURS.followService.well();
        eventually("the next try", () -> stored(ana), ids(post));
        assertThat(deadLetters()).isEmpty();
    }

    @Test
    void withoutDynamoDbMessagesWait() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var post = post(ben, 1);
        int asked = NEIGHBOURS.asked("GET /internal/people/" + ben).size();
        Containers.pause(Stores.DYNAMODB);
        try {
            send("feed-fanout", postCreated(post));
            await().atMost(Duration.ofSeconds(20)).until(() -> NEIGHBOURS.asked("GET /internal/people/" + ben).size() >= asked + 2);
        } finally {
            Containers.goOn(Stores.DYNAMODB);
        }
        eventually("afterwards", () -> stored(ana), ids(post));
    }

    @Test
    void afterAnOutageOfSqsTheWorkersGoOn() throws Exception {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var post = post(ben, 1);
        Containers.pause(Stores.SQS);
        try (var polls = Calls.watch(call -> call instanceof ReceiveMessageRequest)) {
            await().atMost(Duration.ofSeconds(30)).until(() -> polls.seen().size() >= 12);      // each has given up a poll and begun another
        } finally {
            Containers.goOn(Stores.SQS);
        }
        send("feed-fanout", postCreated(post));
        eventually("the next message", () -> stored(ana), ids(post));
    }

    /** From the relay's message to the stored feed, with the queue's own delay, and the trace goes along. */
    @Test
    void aFollowAndAnUnfollowThroughTheQueue() {
        var dan = somebody("dan");
        var ana = reader("ana", dan);
        var posts = List.of(post(dan, 2), post(dan, 1));
        var trace = "4bf92f3577b34da6a3ce929d0e0e4736";
        send("feed-follows", "{\"type\": \"followed\", \"followerId\": \"" + ana + "\", \"authorId\": \"" + dan + "\"}",
                Map.of("traceparent", MessageAttributeValue.builder().dataType("String").stringValue("00-" + trace + "-00f067aa0ba902b7-00").build()));
        eventually("filled up", () -> stored(ana), ids(posts));
        eventually("the page hears of it", () -> newest(ana).get("revision").asLong(), 1L);
        assertThat(Stream.of("GET /internal/people/" + ana + "/following/" + dan, "GET /internal/authors/" + dan + "/posts?limit=200")
                .map(NEIGHBOURS::trace)).allMatch(header -> header.startsWith("00-" + trace));

        NEIGHBOURS.unfollow(ana, dan);
        send("feed-follows", "{\"type\": \"unfollowed\", \"followerId\": \"" + ana + "\", \"authorId\": \"" + dan + "\"}");
        eventually("cleared out", () -> stored(ana), List.of());
        eventually("the page hears of it", () -> newest(ana).get("revision").asLong(), 2L);
    }

    /**
     * The row "follow again, while the unfollow is being cleared out", and then the worker can't ask again. SQS gives the same message out once
     * more, and its count is what tells the handler that something may be half done.
     */
    @Test
    void aMessageThatComesAgainMakesTheFeedFit() throws Exception {
        var dan = somebody("dan");
        var ana = reader("ana", dan);
        var posts = List.of(post(dan, 2), post(dan, 1));
        entries.add(ana, posts);
        NEIGHBOURS.unfollow(ana, dan);
        try (var gate = new Gate(); var _ = Calls.before(call -> call instanceof BatchWriteItemRequest write && write.toString().contains(ana)
                && write.toString().contains("DeleteRequest="), call -> gate.pass());
             var hidden = Calls.watch(call -> call instanceof ChangeMessageVisibilityRequest hide && hide.queueUrl().endsWith("feed-follows"))) {
            send("feed-follows", "{\"type\": \"unfollowed\", \"followerId\": \"" + ana + "\", \"authorId\": \"" + dan + "\"}");
            gate.awaitArrival();
            NEIGHBOURS.follow(ana, dan);                                // whose own message was handled before these deletes
            NEIGHBOURS.followService.refuse(503);
            gate.open();
            await().atMost(Duration.ofSeconds(20)).until(() -> !hidden.seen().isEmpty());
            assertThat(stored(ana)).as("the hole").isEmpty();
            NEIGHBOURS.followService.well();
        }
        eventually("filled up again", () -> stored(ana), ids(posts));
    }

    /** They press after every answer, so that no two in a row are the same: each try ends after three rounds, and waits 2 s, not 4 and then 8. */
    @Test
    void whoPressesTooFastWaitsTwoSeconds() throws Exception {
        var dan = somebody("dan");
        var ana = reader("ana", dan);
        post(dan, 1);
        var question = "GET /internal/people/" + ana + "/following/" + dan;
        try (var hidden = Calls.watch(call -> call instanceof ChangeMessageVisibilityRequest hide && hide.queueUrl().endsWith("feed-follows"));
             var _ = NEIGHBOURS.before(question, () -> {
                 if (NEIGHBOURS.follows(ana, dan)) {
                     NEIGHBOURS.unfollow(ana, dan);
                 } else {
                     NEIGHBOURS.follow(ana, dan);
                 }
             })) {
            send("feed-follows", "{\"type\": \"followed\", \"followerId\": \"" + ana + "\", \"authorId\": \"" + dan + "\"}");
            for (int tries = 1; tries <= 3; tries++) {
                int so = tries;
                await().atMost(Duration.ofSeconds(20)).until(() -> hidden.seen().size() == so);
                assertThat(NEIGHBOURS.asked(question)).as("before the work, and after each of three rounds").hasSize(4 * so);
                assertThat(revision(ana)).as("nothing is settled").isZero();
            }
            assertThat(hidden.seen()).extracting(call -> ((ChangeMessageVisibilityRequest) call).visibilityTimeout()).containsExactly(2, 2, 2);
        }
        eventually("it got through", () -> revision(ana), 1L);
        assertThat(stored(ana)).as("as it stands in the end").hasSize(NEIGHBOURS.follows(ana, dan) ? 1 : 0);
    }
}
