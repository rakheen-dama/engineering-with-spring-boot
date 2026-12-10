package com.engineeringwithspringboot.cdc.profiles;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Episode 7: user profiles in Postgres, the source of truth. */
@Component
public class Profiles {

    private final JdbcClient jdbc;

    Profiles(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long create(String displayName) {
        return jdbc.sql("INSERT INTO profiles (display_name) VALUES (:name) RETURNING id")
                .param("name", displayName).query(Long.class).single();
    }

    void rename(long id, String displayName) {
        jdbc.sql("UPDATE profiles SET display_name = :name WHERE id = :id").param("name", displayName).param("id", id).update();
    }

    String displayName(long id) {
        return jdbc.sql("SELECT display_name FROM profiles WHERE id = :id").param("id", id).query(String.class).single();
    }
}
