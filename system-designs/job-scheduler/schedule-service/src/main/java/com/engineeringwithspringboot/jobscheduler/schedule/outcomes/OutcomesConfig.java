package com.engineeringwithspringboot.jobscheduler.schedule.outcomes;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.NextRun;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Role;
import com.engineeringwithspringboot.jobscheduler.schedule.handover.RunMessage;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobStore;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Planner;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStatus;
import com.engineeringwithspringboot.jobscheduler.schedule.trace.TraceContexts;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import tools.jackson.databind.json.JsonMapper;

/** The watcher role's two listeners: what workers report, and the runs that SQS has given up on. */
@Configuration
class OutcomesConfig {

    private final SqsClient sqs;
    private final TraceContexts traces;
    private final ScheduleProperties properties;
    private final JsonMapper json;

    OutcomesConfig(SqsClient sqs, TraceContexts traces, ScheduleProperties properties, JsonMapper json) {
        this.sqs = sqs;
        this.traces = traces;
        this.properties = properties;
        this.json = json;
    }

    @Bean
    QueueListener outcomeListener(OutcomeStore store, JobStore jobs, Planner planner) {
        var queue = properties.queues().outcomes();
        sqs.createQueue(b -> b.queueName(queue).attributes(Map.of(QueueAttributeName.VISIBILITY_TIMEOUT, "30")));
        return listener(queue, properties.outcomeThreads(), body -> {
            var outcome = json.readValue(body, Outcome.class);
            boolean news = store.apply(outcome);
            if (news && outcome.status() == RunStatus.DONE && properties.nextRun() == NextRun.ON_COMPLETION) {
                var job = jobs.find(outcome.runId().substring(0, outcome.runId().lastIndexOf('@')));
                if (job.schedule().recurring()) {
                    planner.completed(job);
                }
            }
        });
    }

    /**
     * Episode 9: every attempt has been used up, whether the task failed or its worker died. The run's item keeps the
     * last error a worker could report.
     */
    @Bean
    QueueListener deadLetterListener(OutcomeStore store) {
        return listener(properties.queues().dead(), 1, body -> {
            var run = json.readValue(body, RunMessage.class);
            store.apply(new Outcome(run.runId(), RunStatus.FAILED, properties.attempts(), null));
        });
    }

    private QueueListener listener(String queue, int threads, Consumer<String> handler) {
        return new QueueListener(sqs, traces, queue,
                properties.roles().contains(Role.WATCHER) ? threads : 0, properties.longPoll(), handler);
    }
}
