package com.engineeringwithspringboot.jobscheduler.worker.effects;

import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;

/** Episode 10: does what the run is there for. It may have been done before, by a worker that died before it said so. */
public interface Effects {

    void perform(RunMessage run, int attempt);
}
