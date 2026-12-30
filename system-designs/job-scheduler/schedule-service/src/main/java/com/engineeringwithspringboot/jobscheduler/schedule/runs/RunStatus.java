package com.engineeringwithspringboot.jobscheduler.schedule.runs;

/** What has become of a run. */
public enum RunStatus {

    /** Written down, not handed over yet. */
    PENDING,
    /** On its way: in the queue until it is due. */
    SENT,
    RUNNING,
    /** Failed, and will be tried again. */
    RETRYING,
    DONE,
    FAILED,
    /** The job's last run was still going, and its user doesn't want two at once (episode 3c). */
    SKIPPED,
    /** Nobody was there when it was due, and by now a later run of the same job is due too (episode 6). */
    MISSED
}
