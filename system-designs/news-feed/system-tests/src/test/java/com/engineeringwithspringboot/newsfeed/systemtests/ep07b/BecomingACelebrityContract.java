package com.engineeringwithspringboot.newsfeed.systemtests.ep07b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.follows.aws.DynamoMeter;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Episode 7b: an account reaches the threshold (here: 20). Those who followed it before must not lose it. */
abstract class BecomingACelebrityContract extends SystemTest {

    /** follows.flag */
    abstract String flag();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FOLLOWS, "follows.flag", flag()).set(Service.FOLLOWS, "follows.celebrity-threshold", 20);
    }

    @Test
    void nobodyMissesThePostsOfAnAccountThatBecameACelebrity() {
        var early = audience("early", 19, "star");
        awaitWorkers();
        post("star", "first");
        post("star", "to nineteen");
        atOnce(early, fan -> eventually(fan, () -> stored(fan).size(), 2));

        long before = writes();
        api.follow("twentieth", "star");
        long crossing = writes() - before;
        post("star", "to twenty");

        System.out.printf("episode 7b, %s: %d write requests when the 20th follower came%n", flag(), crossing);
        eventually("the twentieth", () -> top("twentieth", 1), List.of("to twenty"));
        // Two posts are stored for each of them, so a page of two is not looked up in any other way.
        atOnce(early, fan -> eventually(fan, () -> top(fan, 2), List.of("to twenty", "to nineteen")));
        assertThat(crossing).as("write requests to become a celebrity").isLessThanOrEqualTo(3);
    }

    private long writes() {
        var meter = system.bean(Service.FOLLOWS, DynamoMeter.class);
        return meter.cost("TransactWriteItems").requests() + meter.cost("UpdateItem").requests();
    }
}
