package com.engineeringwithspringboot.jobscheduler.schedule.runs;

import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.s;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.RunKey;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Where a run is stored (episode 7). The partition is the hour it is due, and a shard: everything due in the same hour
 * would otherwise be written to one partition. The shard is worked out from the job's id rather than drawn at random,
 * so whoever knows the run knows its key. Within a partition, runs are sorted by the time they are due.
 */
@Component
public class RunKeys {

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH").withZone(ZoneOffset.UTC);

    private final boolean sharded;
    private final int shards;

    RunKeys(ScheduleProperties properties) {
        this.sharded = properties.runKey() == RunKey.HOUR_AND_SHARD;
        this.shards = sharded ? properties.shards() : 1;
    }

    public int shards() {
        return shards;
    }

    public int shard(String jobId) {
        return Math.floorMod(jobId.hashCode(), shards);
    }

    public Map<String, AttributeValue> key(String jobId, Instant due) {
        return Map.of("due_hour", s(bucket(due, shard(jobId))), "due_job", s(dueJob(due, jobId)));
    }

    /** A shard's partitions from the hour of {@code from} to the hour of {@code to}. */
    List<String> buckets(int shard, Instant from, Instant to) {
        return Stream.iterate(from.truncatedTo(ChronoUnit.HOURS), hour -> !hour.isAfter(to),
                hour -> hour.plus(1, ChronoUnit.HOURS)).map(hour -> bucket(hour, shard)).toList();
    }

    private String bucket(Instant due, int shard) {
        return HOUR.format(due) + (sharded ? "#" + shard : "");
    }

    /** Epoch milliseconds have 13 digits until the year 2286, so they sort as strings. */
    static String dueJob(Instant due, String jobId) {
        return "%013d.%s".formatted(due.toEpochMilli(), jobId);
    }
}
