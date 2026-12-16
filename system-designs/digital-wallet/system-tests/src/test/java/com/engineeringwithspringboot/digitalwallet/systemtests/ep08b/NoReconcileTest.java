package com.engineeringwithspringboot.digitalwallet.systemtests.ep08b;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ A top-up whose webhook never comes stays PENDING: charged, never credited. */
@Tag("known-broken")
class NoReconcileTest extends ReconcileContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.reconcile", "off");
    }
}
