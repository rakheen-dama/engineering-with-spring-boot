package com.engineeringwithspringboot.showcase.instagram.follow;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Api;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Dynamo;
import com.engineeringwithspringboot.showcase.instagram.follow.support.FollowTest;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Gap 6: a DynamoDB that stands still is a 503 within 4 s, never a 500, and everything goes on afterwards. */
class StoreDownTest extends FollowTest {

    @Test
    void withoutDynamoDbItSaysSo() {
        var ana = somebody("ana");
        var ben = somebody("ben");
        follow(ana, ben);
        Dynamo.whilePaused(() -> {
            for (Supplier<Api.Reply> call : List.<Supplier<Api.Reply>>of(() -> api.get(ana, "/api/people"), () -> api.get(ana, "/api/people/" + ben),
                    () -> follow(ana, ben), () -> unfollow(ana, ben), () -> ask("/internal/people/" + ana + "/following/" + ben))) {
                long began = System.nanoTime();
                var reply = call.get();
                isProblem(reply, 503, "database-unavailable");
                assertThat(reply.headers().firstValue("Retry-After")).contains("1");
                assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(4));
            }
        });
        assertThat(follow(ana, ben).body().get("followers").asInt()).isEqualTo(1);
        assertThat(rowsTo(ben)).isEqualTo(1);
    }
}
