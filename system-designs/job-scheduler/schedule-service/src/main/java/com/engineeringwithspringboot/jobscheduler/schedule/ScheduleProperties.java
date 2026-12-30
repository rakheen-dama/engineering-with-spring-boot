package com.engineeringwithspringboot.jobscheduler.schedule;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The options of the episodes, and the settings; what each means is in schedule-service.yaml. */
@ConfigurationProperties("schedule")
public record ScheduleProperties(Set<Role> roles, Due due, ByUser byUser, NextRun nextRun, Zone zone,
                                 OverlapCheck overlap, Spread spread,
                                 Dispatch dispatch, Waiting waiting, HandOver handOver, CatchUp catchUp,
                                 RunKey runKey, Watchers watchers, Outcomes outcomes,
                                 int shards, Duration pollEvery, Duration lookAhead, Duration slack,
                                 Duration tickEvery, Duration lease, int outcomeThreads, Duration longPoll,
                                 Queues queues, int attempts,
                                 Map<String, QueueClass> tasks) {

    /** SQS hides a message for 15 minutes at most. */
    public static final Duration LONGEST_DELAY = Duration.ofMinutes(15);

    /** Longer than handing a run over takes. A crash leaves the run to the next poll after that. */
    public static final Duration CLAIM = Duration.ofSeconds(10);

    public ScheduleProperties {
        if (slack.compareTo(CLAIM.multipliedBy(2)) < 0) {
            throw new IllegalArgumentException("schedule.slack: a poll could move on past a run that is claimed");
        }
        if (lookAhead.compareTo(LONGEST_DELAY) > 0) {
            throw new IllegalArgumentException("schedule.look-ahead: SQS delays a message by 15 minutes at most");
        }
    }

    public enum Role { API, WATCHER }

    /** Episode 2: how a poll finds what is due. */
    public enum Due { EVALUATE_ALL, RUNS }

    /** Episode 2b: how a user's runs are found. */
    public enum ByUser { SCAN, INDEX }

    /** Episode 3: when a recurring job's next run is written down. */
    public enum NextRun { ON_COMPLETION, ON_HAND_OVER }

    /** Episode 3b: whose ten o'clock. */
    public enum Zone { UTC, JOB }

    /** Episode 3c: when it is decided whether a job's last run is still going. */
    public enum OverlapCheck { AT_HAND_OVER, AT_START }

    /** Episode 12b: where in its window a job runs. */
    public enum Spread { NONE, RANDOM, BY_JOB }

    /** Episode 4: which runs are handed over, and when. */
    public enum Dispatch { POLL_AND_RUN, LOOK_AHEAD, LOOK_AHEAD_AND_DIRECT }

    /** Episode 4b: where a run waits for its second. */
    public enum Waiting { IN_WORKER, DELAYED }

    /** Episode 5: the two steps of handing a run over. */
    public enum HandOver { MARK_THEN_SEND, IGNORE_FAILED, SEND_THEN_MARK }

    /** Episode 6: where a poll begins to read. */
    public enum CatchUp { CURRENT_HOUR, FROM_CURSOR }

    /** Episode 7: the partition key of a run. */
    public enum RunKey { HOUR, HOUR_AND_SHARD }

    /** Episode 7b: who polls what. */
    public enum Watchers { ALL_READ_ALL, LEASED_SHARDS }

    /** Episode 11: which outcome counts. */
    public enum Outcomes { LAST_ARRIVAL, BY_ATTEMPT }

    /** Episode 12: a queue for quick tasks, and one for slow ones. */
    public enum QueueClass { FAST, SLOW }

    public record Queues(String fast, String slow, String dead, String outcomes) {

        public String of(QueueClass queueClass) {
            return queueClass == QueueClass.FAST ? fast : slow;
        }
    }
}
