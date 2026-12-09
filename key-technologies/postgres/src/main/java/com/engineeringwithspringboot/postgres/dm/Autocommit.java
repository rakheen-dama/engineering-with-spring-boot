package com.engineeringwithspringboot.postgres.dm;

import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ❌ No transaction. JDBC connections start in autocommit mode, so Postgres commits each INSERT on its own.
 * When the third kind of row is refused, the thread and the sender's participant row are already durable:
 * an empty conversation nobody asked for.
 */
@Component("autocommit")
class Autocommit implements DmThreads {

    private final DmWrites writes;

    Autocommit(DmWrites writes) {
        this.writes = writes;
    }

    @Override
    public long start(long senderId, List<Long> recipientIds, String firstMessage) {
        return writes.start(senderId, recipientIds, firstMessage);
    }
}
