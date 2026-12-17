package com.engineeringwithspringboot.topk.systemtests.ep08;

/** A table per grain, written with every flush and indexed by (bucket, views DESC): the top 10 is ten index entries. */
class RollupsQueryTest extends WindowQueryContract {

    @Override
    protected String windows() {
        return "rollups";
    }
}
