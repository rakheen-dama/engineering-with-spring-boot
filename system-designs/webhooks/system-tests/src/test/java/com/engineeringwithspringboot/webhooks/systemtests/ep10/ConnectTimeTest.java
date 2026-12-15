package com.engineeringwithspringboot.webhooks.systemtests.ep10;

/** ✅ Every connection's resolved address is checked, at the moment of connecting. */
class ConnectTimeTest extends EgressContract {

    @Override
    protected String egress() {
        return "connect-time";
    }
}
