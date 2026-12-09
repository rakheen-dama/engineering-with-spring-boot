package com.engineeringwithspringboot.postgres.profile;

import com.engineeringwithspringboot.postgres.db.Query;

/** Episode 2b: sign-in looks up the active member with an email. */
public interface ActiveMember {

    /** Returns {@code id}. */
    Query byEmail(String email);
}
