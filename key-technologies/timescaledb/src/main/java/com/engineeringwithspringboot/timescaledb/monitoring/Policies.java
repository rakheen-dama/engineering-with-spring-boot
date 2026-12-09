package com.engineeringwithspringboot.timescaledb.monitoring;

import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Hands the capstone's maintenance to TimescaleDB's job scheduler, against the wall clock. Off in tests, which
 * replay the same procedures with fixed times ({@link Monitoring#maintain}).
 */
@Component
@ConditionalOnBooleanProperty("ewsb.policies.enabled")
class Policies implements ApplicationRunner {

    private final List<Monitoring> strategies;
    private final JdbcTemplate jdbc;

    Policies(List<Monitoring> strategies, JdbcTemplate jdbc) {
        this.strategies = strategies;
        this.jdbc = jdbc;
    }

    /** Some are procedures (CALL), some functions (SELECT); execute() runs either. if_not_exists makes reruns no-ops. */
    @Override
    public void run(ApplicationArguments args) {
        for (var monitoring : strategies) {
            for (var policy : monitoring.policies()) jdbc.execute(policy);
        }
    }
}
