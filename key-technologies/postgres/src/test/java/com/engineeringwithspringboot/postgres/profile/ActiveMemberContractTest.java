package com.engineeringwithspringboot.postgres.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.db.Explain;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PostgresIntegrationTest
public abstract class ActiveMemberContractTest {

    static final String EMAIL = "member123@example.com";
    /** ProfileData: deleted member 123 and active member 80,123 share this email. */
    static final long ACTIVE_ID = ProfileData.MEMBERS - ProfileData.ACTIVE + 123;

    @Autowired Map<String, ActiveMember> strategies;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void findsTheOneActiveMember() {
        var ids = explain.statement(strategies.get(strategy()).byEmail(EMAIL)).query(Long.class).list();

        assertThat(ids).containsExactly(ACTIVE_ID);
    }

    @Test
    void usesThePartialIndex() {
        var plan = explain.plan(strategies.get(strategy()).byEmail(EMAIL));

        assertThat(plan.indexes()).as("plan: %s", plan).containsExactly("members_active_email");
        assertThat(plan.nodes()).as("plan: %s", plan).doesNotContain("Seq Scan");
    }
}
