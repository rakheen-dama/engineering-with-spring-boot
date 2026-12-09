package com.engineeringwithspringboot.postgres.profile;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ {@code status <> 'deleted'} means "active" to us: the CHECK constraint allows nothing else. The planner
 * uses a partial index only when the query's own WHERE clause implies the index's predicate
 * ({@code status = 'active'}), and it does not reason from CHECK constraints. So: Seq Scan.
 */
@Component("partial-predicate-missing")
class PartialPredicateMissing implements ActiveMember {

    @Override
    public Query byEmail(String email) {
        return Query.of("SELECT id FROM members WHERE email = ? AND status <> 'deleted'", email);
    }
}
