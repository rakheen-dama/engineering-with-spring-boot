package com.engineeringwithspringboot.cassandra.placement;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.ONE;
import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.ProtocolVersion;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.metadata.Node;
import com.datastax.oss.driver.api.core.type.codec.TypeCodecs;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.Optional;
import java.util.Set;

/**
 * Episode 3: user profiles, two copies of each. The strategies are the same code on two keyspaces; what differs
 * is the keyspace's replication strategy in {@code cql/schema.cql}, which decides where the copies go.
 */
public abstract class Profiles {

    private final Cql cql;
    private final String keyspace;
    private final PreparedStatement insert;
    private final PreparedStatement select;

    protected Profiles(Cql cql, String keyspace) {
        this.cql = cql;
        this.keyspace = keyspace;
        this.insert = cql.prepare("INSERT INTO " + keyspace + ".profiles (user_id, name) VALUES (?, ?)");
        this.select = cql.prepare("SELECT name FROM " + keyspace + ".profiles WHERE user_id = ?");
    }

    public String keyspace() {
        return keyspace;
    }

    /** Written to both copies (QUORUM of two is two). */
    public void save(long userId, String name) {
        cql.execute(insert.bind(userId, name).setConsistencyLevel(QUORUM));
    }

    /** Read at ONE: any one copy will do, so the profile stays readable while one copy's node is down. */
    public Optional<String> find(long userId, Node coordinator) {
        var statement = select.bind(userId).setConsistencyLevel(ONE);
        if (coordinator != null) statement = statement.setNode(coordinator);
        return Optional.ofNullable(cql.execute(statement).one()).map(row -> row.getString("name"));
    }

    /**
     * The nodes holding the key's copies, as the driver computes them from the token ring and the keyspace's
     * replication settings (the same thing {@code nodetool getendpoints} prints).
     */
    public Set<Node> replicas(long userId) {
        var key = TypeCodecs.BIGINT.encode(userId, ProtocolVersion.DEFAULT);
        return cql.session().getMetadata().getTokenMap().orElseThrow().getReplicas(keyspace, key);
    }
}
