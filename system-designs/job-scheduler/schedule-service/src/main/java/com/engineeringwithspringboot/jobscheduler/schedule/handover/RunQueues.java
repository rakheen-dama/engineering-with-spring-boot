package com.engineeringwithspringboot.jobscheduler.schedule.handover;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.OverlapCheck;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Waiting;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule.Overlap;
import com.engineeringwithspringboot.jobscheduler.schedule.trace.TraceContexts;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.BatchResultErrorEntry;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequestEntry;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends runs to the workers. The queue hides each message until its run is due (episode 4b). worker-service, which
 * reads these queues, creates them; until it has, sending fails and the runs stay PENDING.
 */
@Component
public class RunQueues {

    /** What SendMessageBatch takes. */
    public static final int BATCH = 10;

    private final SqsClient sqs;
    private final ScheduleProperties properties;
    private final TraceContexts traces;
    private final InstantSource clock;
    private final JsonMapper json;
    private final Map<String, String> urls = new ConcurrentHashMap<>();

    RunQueues(SqsClient sqs, ScheduleProperties properties, TraceContexts traces, InstantSource clock, JsonMapper json) {
        this.sqs = sqs;
        this.properties = properties;
        this.traces = traces;
        this.clock = clock;
        // SQS refuses some characters (U+FFFF), and would refuse the message again and again. Escaped, all are ASCII.
        this.json = json.rebuild().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();
    }

    public String queueOf(String task) {
        return properties.queues().of(properties.tasks().get(task));
    }

    /**
     * Sends up to {@link #BATCH} runs of one queue, and returns those that SQS didn't take: it can refuse some of a
     * batch, and answers 200 all the same.
     */
    List<Planned> send(String queue, List<Planned> batch) {
        var url = urls.computeIfAbsent(queue, name -> sqs.getQueueUrl(b -> b.queueName(name)).queueUrl());
        var entries = new ArrayList<SendMessageBatchRequestEntry>();
        for (int i = 0; i < batch.size(); i++) {
            var planned = batch.get(i);
            entries.add(SendMessageBatchRequestEntry.builder().id(String.valueOf(i))
                    .messageBody(json.writeValueAsString(RunMessage.of(planned.run(), planned.job(), overlap(planned))))
                    .delaySeconds(delay(planned.run().due()))
                    .messageAttributes(trace(planned.run().traceparent())).build());
        }
        var refused = sqs.sendMessageBatch(b -> b.queueUrl(url).entries(entries)).failed().stream()
                .map(BatchResultErrorEntry::id).collect(Collectors.toSet());
        return IntStream.range(0, batch.size()).filter(i -> refused.contains(String.valueOf(i)))
                .mapToObj(batch::get).toList();
    }

    /** The worker looks, when the run starts. ❌ at-hand-over: it has been looked at already. */
    private Overlap overlap(Planned planned) {
        return properties.overlap() == OverlapCheck.AT_START ? planned.job().schedule().overlap() : Overlap.ALLOW;
    }

    /** SQS counts whole seconds. Rounded up: a run is up to a second late, and never early. */
    private int delay(Instant due) {
        if (properties.waiting() == Waiting.IN_WORKER) {
            return 0;                                    // ❌ the worker that gets it has to wait, with its hands full
        }
        var wait = Duration.between(clock.instant(), due);
        return wait.isNegative() ? 0 : (int) Math.ceil(wait.toMillis() / 1000.0);
    }

    private Map<String, MessageAttributeValue> trace(String ofTheRun) {
        var traceparent = ofTheRun == null ? traces.current() : ofTheRun;
        return traceparent == null ? Map.of() : Map.of("traceparent",
                MessageAttributeValue.builder().dataType("String").stringValue(traceparent).build());
    }
}
