package com.engineeringwithspringboot.postgres.profile;

import com.engineeringwithspringboot.postgres.db.Query;
import org.springframework.stereotype.Component;

/** Repeats the index's predicate word for word, so the planner can prove the partial index has every answer. */
@Component("partial")
class Partial implements ActiveMember {

    @Override
    public Query byEmail(String email) {
        return Query.of("SELECT id FROM members WHERE email = ? AND status = 'active'", email);
    }
}
