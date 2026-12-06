package com.engineeringwithspringboot.multistep.dbos.versioning;

import com.engineeringwithspringboot.multistep.dbos.DbosOrderSteps;
import com.engineeringwithspringboot.multistep.dbos.DbosOrderWorkflow;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import dev.dbos.transact.DBOS;
import dev.dbos.transact.workflow.StepOptions;
import dev.dbos.transact.workflow.Workflow;
import dev.dbos.transact.workflow.WorkflowClassName;
import java.time.Duration;

/**
 * Episode 10's version of episode 8's mistake: the fraud check is added with no
 * {@code dbos.patch}. An order that was already running recorded "step 1 = reserve";
 * replayed against this code, step 1 is now the fraud check. DBOS notices the step
 * names don't match and fails the workflow with {@code DBOSUnexpectedStepException}.
 *
 * <p>Compensation is left out to keep the class short. It is never registered on the
 * app; a test replays an in-flight order against it.
 */
@WorkflowClassName("DbosOrderWorkflow")
public class UnpatchedDbosOrderWorkflow implements DbosOrderWorkflow {

    private final DBOS dbos;
    private final DbosOrderSteps steps;

    public UnpatchedDbosOrderWorkflow(DBOS dbos, DbosOrderSteps steps) {
        this.dbos = dbos;
        this.steps = steps;
    }

    @Override
    @Workflow(name = "fulfil")
    public OrderStatus fulfil(long orderId, boolean pickRequired, long pickDeadlineMillis) {
        step("charge", () -> steps.charge(orderId));
        step("screenForFraud", () -> steps.screenForFraud(orderId));        // inserted unconditionally
        step("reserve", () -> steps.reserve(orderId));
        step("createLabel", () -> steps.createLabel(orderId));
        if (pickRequired) {
            step("markAwaitingPick", () -> {
                steps.markAwaitingPick(orderId);
                return true;
            });
            dbos.<String>recv(PICKED, Duration.ofMillis(pickDeadlineMillis));
        }
        step("sendConfirmation", () -> steps.sendConfirmation(orderId));
        step("finish", () -> {
            steps.finish(orderId, OrderStatus.COMPLETED);
            return true;
        });
        return OrderStatus.COMPLETED;
    }

    private void step(String name, java.util.function.Supplier<Boolean> step) {
        dbos.<Boolean, RuntimeException>runStep(step::get, new StepOptions(name).withMaxAttempts(5));
    }
}
