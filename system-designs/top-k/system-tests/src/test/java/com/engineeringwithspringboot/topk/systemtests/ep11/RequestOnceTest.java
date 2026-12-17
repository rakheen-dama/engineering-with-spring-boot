package com.engineeringwithspringboot.topk.systemtests.ep11;

/**
 * A request is one Kafka transaction carrying its {@code Idempotency-Key}: all of its views are recorded or none.
 * Each shard counts a key's first copy and skips the others, keeping one row per request it counted.
 */
class RequestOnceTest extends ResendContract {

    @Override
    String requests() {
        return "transactional";
    }

    @Override
    String dedupe() {
        return "request-key";
    }
}
