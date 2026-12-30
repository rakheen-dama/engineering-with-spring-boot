package com.engineeringwithspringboot.jobscheduler.schedule.jobs;

import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.instant;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.n;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.s;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.string;

import com.engineeringwithspringboot.jobscheduler.schedule.Schema;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule.Overlap;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.Run;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;

/** The definitions, by job id. */
@Component
public class JobStore {

    private static final int BATCH = 100;           // BatchGetItem's limit

    private final DynamoDbClient dynamoDb;
    private final RunStore runs;

    JobStore(DynamoDbClient dynamoDb, RunStore runs) {
        this.dynamoDb = dynamoDb;
        this.runs = runs;
    }

    /** Both or neither: a job without a run would never be found again. */
    public void create(Job job, Run first) {
        dynamoDb.transactWriteItems(b -> b.transactItems(
                TransactWriteItem.builder().put(p -> p.tableName(Schema.JOBS).item(item(job))).build(),
                TransactWriteItem.builder().put(p -> p.tableName(Schema.RUNS).item(runs.item(first))).build()));
    }

    /** Without a run (episode 2's ❌ option has none until they are due). */
    public void create(Job job) {
        dynamoDb.putItem(b -> b.tableName(Schema.JOBS).item(item(job)));
    }

    public Job find(String jobId) {
        var item = dynamoDb.getItem(b -> b.tableName(Schema.JOBS).key(Map.of("job_id", s(jobId)))).item();
        return item.isEmpty() ? null : job(item);
    }

    public Map<String, Job> find(Collection<String> jobIds) {
        var found = new HashMap<String, Job>();
        var ids = List.copyOf(jobIds);
        for (int i = 0; i < ids.size(); i += BATCH) {
            var keys = ids.subList(i, Math.min(i + BATCH, ids.size())).stream()
                    .map(id -> Map.of("job_id", s(id))).toList();
            var left = Map.of(Schema.JOBS, KeysAndAttributes.builder().keys(keys).consistentRead(true).build());
            while (!left.isEmpty()) {                                    // DynamoDB may leave some for the next request
                var request = left;
                var response = dynamoDb.batchGetItem(b -> b.requestItems(request));
                response.responses().get(Schema.JOBS).forEach(item -> found.put(item.get("job_id").s(), job(item)));
                left = response.unprocessedKeys();
            }
        }
        return found;
    }

    /** Every job there is (episode 2's ❌ option). */
    public List<Job> all() {
        var all = new ArrayList<Job>();
        dynamoDb.scanPaginator(b -> b.tableName(Schema.JOBS)).items().forEach(item -> all.add(job(item)));
        return all;
    }

    private static Map<String, AttributeValue> item(Job job) {
        var item = new HashMap<>(Map.of("job_id", s(job.jobId()), "user_id", s(job.userId()), "task", s(job.task()),
                "parameters", s(job.parameters()), "created_at", n(job.createdAt())));
        if (job.schedule().recurring()) {
            item.put("cron", s(job.schedule().cron()));
            item.put("zone", s(job.schedule().zone()));
        } else {
            item.put("run_at", n(job.schedule().at()));
        }
        if (job.schedule().overlap() == Overlap.SKIP) {
            item.put("overlap", s(Overlap.SKIP.name()));
        }
        if (job.schedule().window().isPositive()) {
            item.put("window_s", n(job.schedule().window().toSeconds()));
        }
        return item;
    }

    private static Job job(Map<String, AttributeValue> item) {
        var overlap = item.containsKey("overlap") ? Overlap.valueOf(string(item, "overlap")) : Overlap.ALLOW;
        var window = item.containsKey("window_s") ? Duration.ofSeconds(Long.parseLong(item.get("window_s").n()))
                : Duration.ZERO;
        return new Job(string(item, "job_id"), string(item, "user_id"), string(item, "task"), string(item, "parameters"),
                new JobSchedule(instant(item, "run_at"), string(item, "cron"), string(item, "zone"), overlap, window),
                instant(item, "created_at"));
    }
}
