package com.engineeringwithspringboot.multistep.dbos;

import com.engineeringwithspringboot.multistep.dbos.versioning.UnpatchedDbosOrderWorkflow;
import dev.dbos.transact.DBOS;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Tag;

/** Episode 10: the new step without a patch; the in-flight order fails on recovery. Expected to fail. */
@Tag("known-broken")
class UnpatchedDbosVersioningTest extends DbosVersioningContractTest {

    @Override
    protected BiFunction<DBOS, DbosOrderSteps, DbosOrderWorkflow> newCode() {
        return UnpatchedDbosOrderWorkflow::new;
    }
}
