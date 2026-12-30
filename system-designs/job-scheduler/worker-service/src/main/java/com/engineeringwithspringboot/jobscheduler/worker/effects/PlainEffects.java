package com.engineeringwithspringboot.jobscheduler.worker.effects;

import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** ❌ Every attempt is made as if it were the first. */
@Component
@ConditionalOnProperty(name = "worker.effects", havingValue = "none")
class PlainEffects implements Effects {

    private final Outside outside;

    PlainEffects(Outside outside) {
        this.outside = outside;
    }

    @Override
    public void perform(RunMessage run, int attempt) {
        outside.call(run, attempt, null);
    }
}
