package com.engineeringwithspringboot.cdc.profiles;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class CdcInvalidateTest extends ProfileCacheContract {

    @Override
    protected String strategy() {
        return "cdc-invalidate";
    }
}
