package com.engineeringwithspringboot.cassandra.tickets;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.BatchStatement;
import com.datastax.oss.driver.api.core.cql.BoundStatement;
import com.datastax.oss.driver.api.core.cql.DefaultBatchType;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 8b: batch <em>per partition</em>. Rows are grouped by their partition (event, section), and each group
 * goes as UNLOGGED BATCHes of up to 50 rows of that one partition. A batch of one partition is applied as a single
 * mutation, and its routing key is that partition, so the driver's token-aware load balancing sends it straight to a
 * node holding a copy: no forwarding, no warning, and the batches spread over every node.
 */
@Component("token-aware")
class TokenAwareLoader implements TicketLoader {

    static final int ROWS_PER_BATCH = 50;

    private final Cql cql;
    private final LoaderStatements statements;

    TokenAwareLoader(Cql cql, LoaderStatements statements) {
        this.cql = cql;
        this.statements = statements;
    }

    @Override
    public List<Sent> load(long eventId, List<Ticket> tickets) {
        var bySection = new LinkedHashMap<Integer, List<BoundStatement>>();
        for (var t : tickets) bySection.computeIfAbsent(t.sectionId(), s -> new ArrayList<>()).add(statements.insert(eventId, t));
        var batches = new ArrayList<List<BoundStatement>>();
        for (var rows : bySection.values()) {
            for (int i = 0; i < rows.size(); i += ROWS_PER_BATCH) {
                batches.add(rows.subList(i, Math.min(i + ROWS_PER_BATCH, rows.size())));
            }
        }
        var executions = cql.executeAll(batches.stream()
                .map(rows -> BatchStatement.newInstance(DefaultBatchType.UNLOGGED).addAll(rows).setConsistencyLevel(QUORUM))
                .toList());
        var sent = new ArrayList<Sent>();
        for (int i = 0; i < batches.size(); i++) sent.add(new Sent(batches.get(i), executions.get(i)));
        return sent;
    }
}
