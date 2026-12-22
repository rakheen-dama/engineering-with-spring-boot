package com.engineeringwithspringboot.showcase.strava.activity.people;

import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The athletes, each on their own shard. */
@Component
public class People {

    static final String ID = "[a-z][a-z0-9-]{1,31}";
    static final Comparator<Athlete> BY_NAME = Comparator
            .comparing((Athlete athlete) -> athlete.name().toLowerCase(Locale.ROOT)).thenComparing(Athlete::athleteId);
    private static final int EVERYBODY = 100;
    private static final int LONGEST_NAME = 40;

    private final Shards shards;

    People(Shards shards) {
        this.shards = shards;
    }

    public Optional<Athlete> find(String id) {
        return shards.of(id).db().sql("SELECT id, name, country FROM athletes WHERE id = ?").param(id)
                .query(People::map).optional();
    }

    Athlete save(String id, String givenName, String country) {
        if (!id.matches(ID)) {
            throw new InvalidInput("athleteId", "must be a small letter, then 1 to 31 small letters, digits or dashes");
        }
        var name = givenName.strip();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > LONGEST_NAME) {
            throw new InvalidInput("name", "must have 1 to 40 characters");
        }
        if (name.codePoints().anyMatch(Character::isISOControl)) {
            throw new InvalidInput("name", "must not contain control characters");
        }
        shards.of(id).db().sql("""
                INSERT INTO athletes (id, name, country) VALUES (?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET name = excluded.name, country = excluded.country""")
                .params(id, name, country).update();
        return new Athlete(id, name, country);
    }

    /** Those of them who are there. */
    List<Athlete> named(Collection<String> ids) {
        var holding = shards.holding(ids);
        return shards.ask(holding.keySet(), shard -> on(shard, holding.get(shard))).stream().flatMap(List::stream).toList();
    }

    private static List<Athlete> on(Shard shard, List<String> ids) {
        return shard.db().sql("SELECT id, name, country FROM athletes WHERE id = ANY(?)").param(ids.toArray(String[]::new))
                .query(People::map).list();
    }

    /** By name, the first hundred. */
    List<Athlete> everybody() {
        return shards.ask(shards.all(), shard -> shard.db()
                        .sql("SELECT id, name, country FROM athletes ORDER BY lower(name) COLLATE \"C\", id LIMIT ?")
                        .param(EVERYBODY).query(People::map).list())
                .stream().flatMap(List::stream).sorted(BY_NAME).limit(EVERYBODY).toList();
    }

    public static Athlete map(ResultSet row, int n) throws SQLException {
        return new Athlete(row.getString("id"), row.getString("name"), row.getString("country"));
    }
}
