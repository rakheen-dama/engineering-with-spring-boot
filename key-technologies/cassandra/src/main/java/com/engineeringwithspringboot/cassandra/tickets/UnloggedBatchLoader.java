package com.engineeringwithspringboot.cassandra.tickets;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.BatchStatement;
import com.datastax.oss.driver.api.core.cql.BoundStatement;
import com.datastax.oss.driver.api.core.cql.DefaultBatchType;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 8b ❌: the loader sends the file 50 rows at a time as UNLOGGED BATCHes, in file order, so each batch
 * spans many partitions. A batch goes to one coordinator, chosen by its first row's partition; the coordinator
 * splits it, forwards every other row to that row's own replicas and waits for all of them: an extra hop for most
 * rows, and one node holding the whole batch until the slowest replica answers. Cassandra warns on every such batch
 * ({@code unlogged_batch_across_partitions_warn_threshold}, 10 partitions).
 */
@Component("unlogged-batch")
class UnloggedBatchLoader implements TicketLoader {

    static final int ROWS_PER_BATCH = 50;

    private final Cql cql;
    private final LoaderStatements statements;

    UnloggedBatchLoader(Cql cql, LoaderStatements statements) {
        this.cql = cql;
        this.statements = statements;
    }

    @Override
    public List<Sent> load(long eventId, List<Ticket> tickets) {
        var batches = new ArrayList<List<BoundStatement>>();
        for (int i = 0; i < tickets.size(); i += ROWS_PER_BATCH) {
            batches.add(tickets.subList(i, Math.min(i + ROWS_PER_BATCH, tickets.size())).stream()
                    .map(t -> statements.insert(eventId, t)).toList());
        }
        var executions = cql.executeAll(batches.stream()
                .map(rows -> BatchStatement.newInstance(DefaultBatchType.UNLOGGED).addAll(rows).setConsistencyLevel(QUORUM))
                .toList());
        var sent = new ArrayList<Sent>();
        for (int i = 0; i < batches.size(); i++) sent.add(new Sent(batches.get(i), executions.get(i)));
        return sent;
    }
}
