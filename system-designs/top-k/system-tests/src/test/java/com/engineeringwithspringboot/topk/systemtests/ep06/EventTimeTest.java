package com.engineeringwithspringboot.topk.systemtests.ep06;

/** Views are counted at their {@code viewedAt}: a late one is added to its own hour's row. */
class EventTimeTest extends EventTimeContract {

    @Override
    String time() {
        return "event";
    }
}
