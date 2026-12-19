package com.engineeringwithspringboot.strava.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.activity.feed.Feed;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.systemtests.support.Api;
import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Episode 3: Ben scrolls through his five friends' last hundred activities, ten at a time, on a Saturday morning: after
 * every page, another friend saves a run. He must see each of the hundred once, newest first. (The source's SQL has no
 * ORDER BY at all; then PostgreSQL may return the pages in any order. Both options here have one.)
 */
abstract class FeedContract extends SystemTest {

    private static final int SIZE = 10;

    private final ArrayList<UUID> newestFirst = new ArrayList<>();

    /** activity.feed */
    abstract String feed();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.ACTIVITY, "activity.feed", feed());
    }

    @BeforeAll
    void aHundredActivities() {
        api.athlete("ben", "ZA");
        for (int f = 0; f < 5; f++) {
            api.athlete("friend-" + f, "ZA");
            api.friends("ben", "friend-" + f);
        }
        for (int i = 0; i < 100; i++) {
            newestFirst.addFirst(saveRun(i));
        }
    }

    private UUID saveRun(int i) {
        var run = Course.run(i).points(3, EVERY_5_SECONDS, start().plus(Duration.ofMinutes(i)));
        return api.save("friend-" + i % 5, "RUN", run, run.getLast().at());
    }

    @Test
    void everyActivityIsShownOnceWhileFriendsKeepSaving() {
        var shown = new ArrayList<UUID>();
        String cursor = null;
        long readBefore = 0;
        long readForLastPage = 0;
        int more = 100;
        do {
            readBefore = rowsRead();
            var page = api.feed("ben", "FRIENDS", cursor, SIZE);
            readForLastPage = rowsRead() - readBefore;
            page.activities().stream().map(Api.FeedEntry::activityId).forEach(shown::add);
            cursor = page.next();
            saveRun(more++);
        } while (cursor != null && shown.size() < 200);

        System.out.printf("%s: %d shown, %d different; rows read for the last page: %d%n", feed(), shown.size(),
                shown.stream().distinct().count(), readForLastPage);
        assertThat(shown.size()).as("activities shown, of 100").isEqualTo(100);
        assertThat(shown).as("what Ben saw").containsExactlyElementsOf(newestFirst);
    }

    @Test
    void aDeepPageReadsNoMoreThanTheFirst() {
        String cursor = null;
        long read = 0;
        for (int page = 0; page < 8; page++) {
            long before = rowsRead();
            cursor = api.feed("ben", "FRIENDS", cursor, SIZE).next();
            read = rowsRead() - before;
        }
        assertThat(read).as("rows read from %d shards for the 8th page of %d", system.shards(), SIZE)
                .isLessThanOrEqualTo((long) system.shards() * (SIZE + 1));
    }

    private long rowsRead() {
        return system.bean(Service.ACTIVITY, Feed.class).rowsRead();
    }
}
