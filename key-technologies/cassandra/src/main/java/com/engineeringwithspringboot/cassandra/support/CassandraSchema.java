package com.engineeringwithspringboot.cassandra.support;

import com.datastax.oss.driver.api.core.CqlSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Creates the keyspaces and tables in {@code cql/schema.cql} once the session is up. Cassandra has no Flyway;
 * every statement is {@code IF NOT EXISTS}, and the driver waits for all three nodes to agree on the schema after
 * each one. {@link Cql} depends on this bean, so the tables exist before any strategy prepares a statement.
 */
@Component
public class CassandraSchema implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(CassandraSchema.class);

    private final CqlSession session;

    CassandraSchema(CqlSession session) {
        this.session = session;
    }

    @Override
    public void afterPropertiesSet() {
        String cql;
        try {
            cql = new ClassPathResource("cql/schema.cql").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        var statements = Arrays.stream(cql.replaceAll("(?m)^\\s*--.*$", "").split(";"))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        statements.forEach(session::execute);
        log.info("Cassandra schema ready ({} statements from cql/schema.cql)", statements.size());
    }
}
