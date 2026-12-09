package com.engineeringwithspringboot.postgres.dm;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The three inserts. Both strategies run exactly these; only the transaction around them differs. */
@Component
class DmWrites {

    private final JdbcClient jdbc;

    DmWrites(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long start(long senderId, List<Long> recipientIds, String firstMessage) {
        long threadId = jdbc.sql("INSERT INTO dm_threads DEFAULT VALUES RETURNING id").query(Long.class).single();
        jdbc.sql("INSERT INTO dm_participants (thread_id, user_id) VALUES (?, ?)").params(threadId, senderId).update();
        for (long recipient : recipientIds) {
            // A recipient who is not a user: Postgres refuses this row with SQLSTATE 23503.
            jdbc.sql("INSERT INTO dm_participants (thread_id, user_id) VALUES (?, ?)").params(threadId, recipient).update();
        }
        jdbc.sql("INSERT INTO dm_messages (thread_id, sender_id, body) VALUES (?, ?, ?)")
                .params(threadId, senderId, firstMessage).update();
        return threadId;
    }
}
