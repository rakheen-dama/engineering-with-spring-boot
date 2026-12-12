package com.engineeringwithspringboot.cassandra.consistency;

import com.datastax.oss.driver.api.core.ConsistencyLevel;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.cql.Statement;
import com.datastax.oss.driver.api.core.metadata.Node;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.Optional;

/**
 * Episodes 4 and 5: change a display name, read it back. Every name has three copies; the consistency level says
 * how many of them must answer before Cassandra replies. W copies written plus R copies read add up to more than
 * three only if every read overlaps the latest write: QUORUM + QUORUM = 2 + 2 > 3, ONE + ONE = 2 is not.
 *
 * <p>{@code via} picks the coordinator (null lets the driver choose). Any node can coordinate; the one that
 * happens to hold a stale copy is the one that shows it.
 */
public abstract class DisplayNames {

    private final Cql cql;
    private final ConsistencyLevel write;
    private final ConsistencyLevel read;
    private final PreparedStatement insert;
    private final PreparedStatement select;

    protected DisplayNames(Cql cql, ConsistencyLevel write, ConsistencyLevel read) {
        this.cql = cql;
        this.write = write;
        this.read = read;
        this.insert = cql.prepare("INSERT INTO accounts.display_names (user_id, name) VALUES (?, ?)");
        this.select = cql.prepare("SELECT name FROM accounts.display_names WHERE user_id = ?");
    }

    public void rename(long userId, String name, Node via) {
        cql.execute(through(insert.bind(userId, name).setConsistencyLevel(write), via));
    }

    public Optional<String> name(long userId, Node via) {
        return Optional.ofNullable(cql.execute(through(select.bind(userId).setConsistencyLevel(read), via)).one())
                .map(row -> row.getString("name"));
    }

    private static <S extends Statement<S>> S through(S statement, Node via) {
        return via == null ? statement : statement.setNode(via);
    }
}
