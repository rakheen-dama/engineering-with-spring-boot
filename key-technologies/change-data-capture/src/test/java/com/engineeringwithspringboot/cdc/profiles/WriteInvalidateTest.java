package com.engineeringwithspringboot.cdc.profiles;

class WriteInvalidateTest extends ProfileCacheContract {

    @Override
    protected String strategy() {
        return "write-invalidate";
    }
}
