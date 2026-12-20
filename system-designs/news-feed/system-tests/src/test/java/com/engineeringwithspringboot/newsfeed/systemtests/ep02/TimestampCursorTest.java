package com.engineeringwithspringboot.newsfeed.systemtests.ep02;

import org.junit.jupiter.api.Tag;

/** ❌ "Older than the last post's time" also means: not the others of that millisecond. */
@Tag("known-broken")
class TimestampCursorTest extends PagingContract {

    @Override
    String cursor() {
        return "timestamp";
    }
}
