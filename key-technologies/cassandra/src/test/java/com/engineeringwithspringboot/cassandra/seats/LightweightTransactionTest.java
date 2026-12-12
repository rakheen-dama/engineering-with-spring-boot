package com.engineeringwithspringboot.cassandra.seats;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Trace;
import org.junit.jupiter.api.Test;

class LightweightTransactionTest extends SeatHoldsContractTest {

    @Override
    protected String strategy() {
        return "lwt";
    }

    /** What one uncontended hold costs: the trace shows the Paxos round the replicas run before the write. */
    @Test
    void oneHoldRunsAPaxosRound() {
        long event = Ids.fresh();
        var traced = cql.traced(() -> holds().hold(event, "B-1", 7));
        var trace = Trace.of(cql.session(), traced.executions());
        System.out.println("One uncontended LWT hold, " + trace);
        assertThat(traced.result()).isTrue();
        assertThat(trace.mentions("CAS precondition")).as("%s", trace).isTrue();
    }
}
