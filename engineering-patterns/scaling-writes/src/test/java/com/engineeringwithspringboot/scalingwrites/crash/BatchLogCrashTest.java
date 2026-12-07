package com.engineeringwithspringboot.scalingwrites.crash;

import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch.Moment;
import org.junit.jupiter.api.Test;

class BatchLogCrashTest extends CrashContractTest {

    @Override
    protected String strategyKey() {
        return "batch-log";
    }

    /**
     * Only a log-based writer has this moment: the batch is committed, then the writer dies and
     * the same records are delivered again. The offsets stored with the counts must skip them.
     */
    @Test
    void aCrashAfterTheBatchCommits_doesNotCountItTwice() throws Exception {
        assertSurvivesCrash(Moment.AFTER_COMMIT);
    }
}
