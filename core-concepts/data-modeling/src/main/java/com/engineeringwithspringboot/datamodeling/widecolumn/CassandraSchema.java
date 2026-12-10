package com.engineeringwithspringboot.datamodeling.widecolumn;

import com.datastax.oss.driver.api.core.CqlSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Episodes 7 and 7b: creates the keyspaces and tables in {@code cql/schema.cql} at startup. */
@Component
class CassandraSchema implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CassandraSchema.class);

    private final CqlSession session;

    CassandraSchema(CqlSession session) {
        this.session = session;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        var cql = new ClassPathResource("cql/schema.cql").getContentAsString(StandardCharsets.UTF_8)
                .replaceAll("(?m)^\\s*--.*$", "");
        var statements = Arrays.stream(cql.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        statements.forEach(session::execute);
        log.info("Cassandra schema ready ({} statements from cql/schema.cql)", statements.size());
    }
}
