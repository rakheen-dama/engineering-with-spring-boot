package com.engineeringwithspringboot.jobscheduler.worker.effects;

import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Sends the run's id along as an idempotency key, the same with every attempt. Whoever has the effect can remember the
 * key together with it, in one transaction; nobody else can.
 */
@Component
@ConditionalOnProperty(name = "worker.effects", havingValue = "idempotency-key")
class KeyedEffects implements Effects {

    private final Outside outside;

    KeyedEffects(Outside outside) {
        this.outside = outside;
    }

    @Override
    public void perform(RunMessage run, int attempt) {
        outside.call(run, attempt, run.runId());
    }
}
