package com.engineeringwithspringboot.kafka.poison;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;

/**
 * Test-only seam: called before a notification is handed to the mail gateway, so a test can make the
 * gateway fail for a while. The application defines no bean for it; only the contract tests do.
 */
public interface DeliveryHook {

    void beforeSend(ParcelScan scan);
}
