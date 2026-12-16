package com.engineeringwithspringboot.youtube.systemtests.ep09;

/** Reports update Redis; each flush writes the latest position of each viewer that reported since the last one. */
class WriteBehindTest extends ProgressStoreContract {

    @Override
    protected String store() {
        return "write-behind";
    }
}
