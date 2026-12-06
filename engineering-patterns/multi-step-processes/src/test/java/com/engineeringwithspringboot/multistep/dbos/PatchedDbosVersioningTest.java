package com.engineeringwithspringboot.multistep.dbos;

import dev.dbos.transact.DBOS;
import java.util.function.BiFunction;

/** Episode 10: {@code dbos.patch("fraud-check")} keeps old orders on the old path. */
class PatchedDbosVersioningTest extends DbosVersioningContractTest {

    @Override
    protected BiFunction<DBOS, DbosOrderSteps, DbosOrderWorkflow> newCode() {
        return DbosOrderWorkflowImpl::new;
    }
}
