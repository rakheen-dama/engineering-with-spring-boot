package com.engineeringwithspringboot.kafka.exactlyonce;

/**
 * Test-only seam: called after a batch's confirmations have been sent and before the input offsets are
 * committed, so a test can kill the processor in between. The application defines no bean for it.
 */
public interface CommitHook {

    void beforeCommit();
}
