package com.engineeringwithspringboot.jobscheduler.schedule.handover;

import java.util.List;

/**
 * Episode 5. Handing a run over takes two steps in two systems: send the message, and mark the run as sent. Anything
 * can happen between them, and either can fail.
 */
interface Sender {

    /** At most {@link RunQueues#BATCH} runs for one queue. Returns the runs that still have to be sent. */
    List<Planned> send(String queue, List<Planned> batch);
}
