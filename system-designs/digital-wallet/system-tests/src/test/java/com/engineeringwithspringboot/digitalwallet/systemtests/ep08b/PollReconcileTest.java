package com.engineeringwithspringboot.digitalwallet.systemtests.ep08b;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** The reconciler asks the network about anything still open after a while. */
class PollReconcileTest extends ReconcileContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.reconcile", "poll");
    }
}
