package com.engineeringwithspringboot.topk.systemtests.ep02;

import org.junit.jupiter.api.Tag;

/**
 * ❌ At the rollover every reader misses the new hour's key at once (a hundred computations), and the cached answer
 * hides the late view until its TTL runs out.
 */
@Tag("known-broken")
class CacheAsideReadsTest extends ReadsContract {

    @Override
    String reads() {
        return "cache-aside";
    }
}
