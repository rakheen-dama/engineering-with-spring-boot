package com.engineeringwithspringboot.showcase.youtube.video.people;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Everybody there is. Only a migration adds people, so they are read once, at the start: who is asking is known without
 * Postgres, and a clip that Redis has can be watched while the database is away.
 */
@Component
public class People {

    private final Map<String, Person> byId = new LinkedHashMap<>();

    People(JdbcClient jdbc) {
        jdbc.sql("""
                SELECT p.id, p.name, p.role, b.id AS bench, b.name AS bench_name
                FROM people p LEFT JOIN benches b ON b.maker = p.id
                ORDER BY p.role = 'maker' DESC, p.name""")
                .query((row, n) -> new Person(row.getString("id"), row.getString("name"),
                        Person.Role.valueOf(row.getString("role")), row.getString("bench") == null ? null
                        : new Bench(row.getString("bench"), row.getString("bench_name"))))
                .list().forEach(person -> byId.put(person.id(), person));
    }

    /** Makers first, then by name. */
    public List<Person> all() {
        return List.copyOf(byId.values());
    }

    public Optional<Person> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** The one whose bench this is. */
    public Optional<Person> atBench(String bench) {
        return byId.values().stream().filter(p -> p.isMaker() && p.bench().id().equals(bench)).findFirst();
    }
}
