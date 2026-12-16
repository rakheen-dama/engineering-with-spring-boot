package com.engineeringwithspringboot.paymentsystem.systemtests.ep02;

/** Signed requests: the signature covers the body, the timestamp bounds its life, the nonce makes it single-use. */
class SignedRequestsTest extends AuthContract {

    @Override
    protected String option() {
        return "signed";
    }
}
