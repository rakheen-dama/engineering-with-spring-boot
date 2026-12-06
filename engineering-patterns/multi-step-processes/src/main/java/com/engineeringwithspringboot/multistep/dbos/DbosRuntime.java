package com.engineeringwithspringboot.multistep.dbos;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import dev.dbos.transact.DBOS;
import dev.dbos.transact.config.DBOSConfig;
import javax.sql.DataSource;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Starts DBOS inside the app, on the app's own connection pool. Wired by hand (no
 * starter) for the same reason as Temporal: a few lines, nothing hidden.
 *
 * <ul>
 *   <li>DBOS keeps its bookkeeping in a {@code dbos} schema it creates and migrates
 *       itself, next to (not inside) Flyway's tables.</li>
 *   <li>On {@code launch()} it resumes every unfinished workflow recorded under this
 *       instance's executor id. That is the whole recovery story: restart the same
 *       instance and its work carries on. Another instance's work is only picked up
 *       if someone asks for it ({@code resumeWorkflow}) or by DBOS's paid Conductor.</li>
 *   <li>Patching is on from day one. Without it, DBOS versions workflows by a hash of
 *       their code, and a deploy silently strands every workflow already running.</li>
 * </ul>
 */
@Component
public class DbosRuntime implements SmartLifecycle {

    private final DataSource dataSource;
    private final DbosOrderSteps steps;
    private final String executorId;
    private volatile DBOS dbos;
    private volatile DbosOrderWorkflow workflow;

    public DbosRuntime(DataSource dataSource, DbosOrderSteps steps, MultiStepProperties properties) {
        this.dataSource = dataSource;
        this.steps = steps;
        this.executorId = properties.dbos().executorId();
    }

    @Override
    public synchronized void start() {
        if (dbos != null) {
            return;
        }
        var instance = new DBOS(DBOSConfig.defaults("multi-step-processes")
                .withDataSource(dataSource)
                .withExecutorId(executorId)
                .withEnablePatching());
        workflow = instance.registerProxy(DbosOrderWorkflow.class, new DbosOrderWorkflowImpl(instance, steps));
        instance.launch();
        dbos = instance;
    }

    @Override
    public synchronized void stop() {
        if (dbos != null) {
            dbos.shutdown();
            dbos = null;
        }
    }

    @Override
    public boolean isRunning() {
        return dbos != null;
    }

    /** Start before the web server accepts requests, stop after it has stopped taking them. */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 4096;
    }

    public DBOS dbos() {
        return running(dbos);
    }

    /** The proxy DBOS wraps around the workflow: calls through it are durable. */
    public DbosOrderWorkflow workflow() {
        return running(workflow);
    }

    private <T> T running(T value) {
        if (value == null) {
            throw new IllegalStateException("DBOS is not running");
        }
        return value;
    }
}
