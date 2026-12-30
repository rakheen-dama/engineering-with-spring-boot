package com.engineeringwithspringboot.jobscheduler.schedule.handover;

import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStatus;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStore;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** ❌ The right order, but the call returned, so all of it must have been sent. */
@Component
@ConditionalOnProperty(name = "schedule.hand-over", havingValue = "ignore-failed")
class IgnoreFailed implements Sender {

    private final RunQueues queues;
    private final RunStore runs;

    IgnoreFailed(RunQueues queues, RunStore runs) {
        this.queues = queues;
        this.runs = runs;
    }

    @Override
    public List<Planned> send(String queue, List<Planned> batch) {
        queues.send(queue, batch);
        batch.forEach(p -> runs.mark(p.run(), RunStatus.SENT));
        return List.of();
    }
}
