package com.engineeringwithspringboot.jobscheduler.schedule.handover;

import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStatus;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStore;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** ❌ Mark first, so that nobody sends it twice. After a crash in between, nobody sends it at all. */
@Component
@ConditionalOnProperty(name = "schedule.hand-over", havingValue = "mark-then-send")
class MarkThenSend implements Sender {

    private final RunQueues queues;
    private final RunStore runs;

    MarkThenSend(RunQueues queues, RunStore runs) {
        this.queues = queues;
        this.runs = runs;
    }

    @Override
    public List<Planned> send(String queue, List<Planned> batch) {
        batch.forEach(p -> runs.mark(p.run(), RunStatus.SENT));
        return queues.send(queue, batch);
    }
}
