package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerHooks;
import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.ObjIntConsumer;

/** The workers' hooks: what they started, and where one dies. */
public final class Deaths implements WorkerHooks {

    /** Thrown where a worker's process ends: after it, nothing is reported, and no heartbeat sent. */
    public static final class Died extends Error {

        public Died() {
            super("died");
        }
    }

    private final List<RunMessage> started = new CopyOnWriteArrayList<>();
    private volatile ObjIntConsumer<RunMessage> before = (run, attempt) -> { };
    private volatile ObjIntConsumer<RunMessage> after = (run, attempt) -> { };

    public void beforeCalling(ObjIntConsumer<RunMessage> action) {
        before = action;
    }

    public void afterCalling(ObjIntConsumer<RunMessage> action) {
        after = action;
    }

    public List<RunMessage> started() {
        return List.copyOf(started);
    }

    @Override
    public void beforeCall(RunMessage run, int attempt) {
        started.add(run);
        before.accept(run, attempt);
    }

    @Override
    public void afterCall(RunMessage run, int attempt) {
        after.accept(run, attempt);
    }
}
