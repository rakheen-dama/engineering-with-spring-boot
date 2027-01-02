package com.engineeringwithspringboot.showcase.instagram.follow.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Api;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.follow.support.FollowTest;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Queues;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.model.Message;
import tools.jackson.databind.JsonNode;

/** What feed-service hears: one message for a follow, one for its end, and none for what changed nothing. */
class FollowStreamTest extends FollowTest {

    @Test
    void aFollowAndItsEndAreSentOnceEachInTheirOrder() {
        var queue = Queues.create("feed-follows");
        var ana = somebody("ana");
        var ben = somebody("ben");
        follow(ana, ben);
        var trace = dynamoDb.getItem(b -> b.tableName("follows").key(Follows.key(ana, ben))).item().get("traceparent").s();
        follow(ana, ben);
        unfollow(ana, ben);
        unfollow(ana, ben);
        follow(ben, ana);

        var sent = new ArrayList<Message>();
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            Queues.take(queue).stream().filter(message -> message.body().contains(ana)).forEach(sent::add);
            return sent.size() >= 3;
        });
        assertThat(sent).allSatisfy(message -> assertThat(Contracts.message("follow-changed", message.body())).isEmpty());
        assertThat(sent).extracting(message -> Api.JSON.readTree(message.body())).containsExactlyInAnyOrder(
                changed("followed", ana, ben), changed("unfollowed", ana, ben), changed("followed", ben, ana));
        var traces = sent.stream().filter(message -> message.body().contains("\"followed\"") && message.body().contains("\"followerId\":\"" + ana))
                .map(message -> message.messageAttributes().get("traceparent").stringValue()).toList();
        assertThat(traces).as("the trace of the request that wrote it").isEqualTo(List.of(trace));
        assertThat(sent.stream().filter(message -> message.body().contains("unfollowed"))).allMatch(message -> message.messageAttributes().isEmpty());
    }

    private static JsonNode changed(String type, String follower, String author) {
        return Api.JSON.createObjectNode().put("type", type).put("followerId", follower).put("authorId", author);
    }
}
