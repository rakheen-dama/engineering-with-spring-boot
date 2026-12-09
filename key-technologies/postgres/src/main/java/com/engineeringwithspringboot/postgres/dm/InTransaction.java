package com.engineeringwithspringboot.postgres.dm;

import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The same three inserts between BEGIN and COMMIT. When Postgres refuses a row, the exception rolls the
 * transaction back, and the rows written before it are never visible to anyone.
 */
@Component("transaction")
class InTransaction implements DmThreads {

    private final DmWrites writes;

    InTransaction(DmWrites writes) {
        this.writes = writes;
    }

    @Override
    @Transactional
    public long start(long senderId, List<Long> recipientIds, String firstMessage) {
        return writes.start(senderId, recipientIds, firstMessage);
    }
}
