package com.engineeringwithspringboot.kafka.commits;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;

/**
 * Test-only seam: called just before a scan is applied, so a test can kill the consumer mid-batch.
 * The application defines no bean for it; only the contract tests do.
 */
public interface ApplyHook {

    void beforeApply(ParcelScan scan);
}
