package com.engineeringwithspringboot.postgres.dm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.db.SqlStates;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@PostgresIntegrationTest
public abstract class DmThreadsContractTest {

    static final long NOT_A_USER = 999_999;

    @Autowired Map<String, DmThreads> strategies;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    DmThreads dms() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE dm_messages, dm_participants, dm_threads").update();
    }

    @Test
    void aThreadHasItsParticipantsAndFirstMessage() {
        long thread = dms().start(1, List.of(2L, 3L), "hello");

        assertThat(count("dm_participants WHERE thread_id = " + thread)).isEqualTo(3);
        assertThat(count("dm_messages WHERE thread_id = " + thread)).isEqualTo(1);
    }

    @Test
    void aRefusedParticipantLeavesNothingBehind() {
        var error = catchThrowable(() -> dms().start(1, List.of(2L, NOT_A_USER), "hello"));

        assertThat(SqlStates.of(error)).as("Postgres refuses the participant (foreign key violation)")
                .isEqualTo(SqlStates.FOREIGN_KEY_VIOLATION);
        assertThat(List.of(count("dm_threads"), count("dm_participants"), count("dm_messages")))
                .as("rows left in dm_threads, dm_participants, dm_messages after the refused request")
                .containsExactly(0L, 0L, 0L);
    }

    private long count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Long.class).single();
    }
}
