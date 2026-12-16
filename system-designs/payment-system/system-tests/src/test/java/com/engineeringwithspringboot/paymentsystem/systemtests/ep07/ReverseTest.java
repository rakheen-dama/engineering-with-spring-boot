package com.engineeringwithspringboot.paymentsystem.systemtests.ep07;

/** A timeout reversal voids the authorization at once (approved or not), then the charge is a decline and the customer pays again, once. */
class ReverseTest extends TimeoutContract {

    @Override
    protected String option() {
        return "reverse";
    }
}
