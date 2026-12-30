package com.engineeringwithspringboot.jobscheduler.worker.run;

/** Episode 9: a task has failed. Try again later, but not for ever. */
interface Retries {

    void failed(Received received, Exception error);
}
