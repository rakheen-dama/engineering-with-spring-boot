package com.engineeringwithspringboot.showcase.topk.loaningest;

import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code ingest.*} part of loan-ingest.yaml, which says what each is for. */
@ConfigurationProperties("ingest")
public record IngestProperties(int instance, int producers, Duration sendTimeout, Duration producerWait, Topics topics, int maxLoans,
                               Duration oldest, Duration maxAhead, Passes passes) {

    public record Topics(String loans, boolean create, int partitions, short replicas, Duration retention) {
    }

    /** @param blocked ids of desks */
    public record Passes(String key, Set<String> blocked) {

        public static final String DESK_ID = "[a-z0-9][a-z0-9-]{0,31}";

        public Passes {
            Secrets.require("DESK_PASS_KEY", key);
            if (!blocked.stream().allMatch(id -> id.matches(DESK_ID))) {        // it would block nobody
                throw new IllegalStateException("BLOCKED_DESKS needs ids of desks with commas between them");
            }
        }

        @Override
        public String toString() {
            return "Passes[blocked " + blocked + "]";
        }
    }
}
