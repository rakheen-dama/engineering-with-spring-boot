package com.engineeringwithspringboot.jobscheduler.schedule.handover;

import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStatus;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStore;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Send first, then mark what SQS took. A crash in between leaves the run PENDING, and it is sent once more: at least
 * once. Workers have to cope with a second message anyway (episode 10).
 */
@Component
@ConditionalOnProperty(name = "schedule.hand-over", havingValue = "send-then-mark")
class SendThenMark implements Sender {

    private final RunQueues queues;
    private final RunStore runs;

    SendThenMark(RunQueues queues, RunStore runs) {
        this.queues = queues;
        this.runs = runs;
    }

    @Override
    public List<Planned> send(String queue, List<Planned> batch) {
        var refused = queues.send(queue, batch);
        batch.stream().filter(p -> !refused.contains(p)).forEach(p -> runs.mark(p.run(), RunStatus.SENT));
        return refused;
    }
}
