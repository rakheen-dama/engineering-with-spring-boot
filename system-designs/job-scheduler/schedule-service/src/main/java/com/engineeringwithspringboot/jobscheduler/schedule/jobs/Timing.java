package com.engineeringwithspringboot.jobscheduler.schedule.jobs;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Spread;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Zone;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.CRC32;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

/** When a job is due: by its schedule (episode 3b), and where in its window (episode 12b). */
@Component
public class Timing {

    private static final int HOUR_FIELD = 2;

    private final Zone zone;
    private final Spread spread;

    Timing(ScheduleProperties properties) {
        this.zone = properties.zone();
        this.spread = properties.spread();
    }

    /** A new job's first run. */
    public Instant first(Job job, Instant created) {
        var schedule = job.schedule();
        return (schedule.recurring() ? onTheDot(schedule, created) : schedule.at()).plus(offset(job));
    }

    /** The run after the one due at {@code due}; null if there is none. */
    public Instant next(Job job, Instant due) {
        var offset = offset(job);
        // Back to where the schedule put that run. ❌ random: nobody knows any more, so on from wherever it was.
        var next = onTheDot(job.schedule(), spread == Spread.RANDOM ? due : due.minus(offset));
        return next == null ? null : next.plus(offset);
    }

    /**
     * Always the same for the same job. That spreads the jobs, keeps each one's runs a day apart, and above all it can be
     * worked out again: after a crash the next run is written once more, and it is the same run.
     */
    private Duration offset(Job job) {
        long window = job.schedule().window().toSeconds();
        if (window == 0) {
            return Duration.ZERO;
        }
        return switch (spread) {
            case NONE -> Duration.ZERO;                                                    // ❌ all of them at once
            case RANDOM -> Duration.ofSeconds(ThreadLocalRandom.current().nextLong(window));
            case BY_JOB -> {
                var hash = new CRC32();
                hash.update(job.jobId().getBytes(StandardCharsets.UTF_8));
                yield Duration.ofSeconds(hash.getValue() % window);
            }
        };
    }

    /** The first time after {@code after} by the cron expression; null if there is none (the 30th of February). */
    Instant onTheDot(JobSchedule schedule, Instant after) {
        var cron = CronExpression.parse(schedule.cron());
        // ❌ UTC: "every day at ten" is ten o'clock in Greenwich, and in Berlin eleven or twelve.
        var in = zone == Zone.UTC ? ZoneOffset.UTC : ZoneId.of(schedule.zone());
        var next = cron.next(after.atZone(in));
        while (next != null && secondTimeTonight(schedule.cron(), next)) {
            next = cron.next(next);
        }
        return next == null ? null : next.toInstant();
    }

    /**
     * In the night the clocks go back, 02:30 comes twice, and Spring's CronExpression returns both. A job for a fixed
     * hour runs once, the first time. A job for every hour does run in both: an hour has passed. (A time that doesn't
     * exist, in the night the clocks go forward, is skipped; EventBridge Scheduler does the same.)
     */
    private static boolean secondTimeTonight(String cron, ZonedDateTime time) {
        var hours = cron.split(" +")[HOUR_FIELD];
        return !hours.contains("*") && !hours.contains("/")
                && time.withEarlierOffsetAtOverlap().toInstant().isBefore(time.toInstant());
    }
}
