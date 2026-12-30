package com.engineeringwithspringboot.jobscheduler.worker.run;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import com.engineeringwithspringboot.jobscheduler.worker.effects.TaskFailed;
import com.engineeringwithspringboot.jobscheduler.worker.trace.TraceContexts;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.json.JsonMapper;

/** Reports to schedule-service, by a queue it reads when it can: workers go on without it (episode 11). */
@Component
class Outcomes {

    enum Status { RUNNING, RETRYING, DONE, FAILED, SKIPPED }

    /** contracts/events/outcome.schema.json */
    record Outcome(String runId, Status status, int attempt, String error) {
    }

    private static final int LONGEST_ERROR = 300;

    private final SqsClient sqs;
    private final TraceContexts traces;
    private final JsonMapper json;
    private final String queue;
    private volatile String url;

    Outcomes(SqsClient sqs, TraceContexts traces, JsonMapper json, WorkerProperties properties) {
        this.sqs = sqs;
        this.traces = traces;
        this.json = json.rebuild().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();   // SQS refuses some characters
        this.queue = properties.names().outcomes();
    }

    void report(Received received, Status status, Exception error) {
        if (url == null) {
            url = sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
        }
        // Users read this. What isn't written for them stays in the log.
        var text = error == null ? null : error instanceof TaskFailed ? error.getMessage() : "something went wrong";
        var body = json.writeValueAsString(new Outcome(received.run().runId(), status, received.attempt(),
                text == null ? null : text.substring(0, Math.min(text.length(), LONGEST_ERROR))));
        var traceparent = traces.current();
        sqs.sendMessage(b -> b.queueUrl(url).messageBody(body).messageAttributes(traceparent == null ? Map.of()
                : Map.of("traceparent", MessageAttributeValue.builder().dataType("String").stringValue(traceparent)
                        .build())));
    }
}
