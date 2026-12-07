package com.engineeringwithspringboot.longrunningtasks.export;

/** Episode 7: a job ran longer than its queue allows, and was stopped between two pages. */
public class Overrun extends RuntimeException {

    public Overrun(long jobId) {
        super("job " + jobId + " ran past its queue's time limit", null, false, false);
    }
}
