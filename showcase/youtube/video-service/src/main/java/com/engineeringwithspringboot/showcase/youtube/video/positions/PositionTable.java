package com.engineeringwithspringboot.showcase.youtube.video.positions;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

/** Positions in Postgres, at most 5 s behind Redis. */
@Component
class PositionTable {

    private static final String COLUMNS = "p.person, p.clip_id, p.viewing, p.ordering, p.position, p.reported_at";

    private final JdbcClient jdbc;

    PositionTable(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A number larger than every one before it, whoever it was for. */
    long nextViewing() {
        return jdbc.sql("SELECT nextval('viewings')").query(Long.class).single();
    }

    Optional<Position> find(Place place) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM positions p WHERE p.person = ? AND p.clip_id = ?")
                .params(place.person(), place.clip()).query(PositionTable::position).optional();
    }

    /**
     * Saves these, each unless a later report is there already, in one statement. Always in the same order, so that two
     * instances saving the same ones wait for each other instead of locking up. A position without a clip or a person any
     * more is left out.
     */
    void save(Map<Place, Position> positions) {
        var places = List.copyOf(positions.keySet());
        jdbc.sql("""
                INSERT INTO positions (person, clip_id, viewing, ordering, position, reported_at)
                SELECT r.person, r.clip_id, r.viewing, r.ordering, r.position, r.reported_at
                FROM unnest(?, ?, ?, ?, ?, ?) AS r (person, clip_id, viewing, ordering, position, reported_at)
                JOIN people ON people.id = r.person JOIN clips ON clips.id = r.clip_id
                ORDER BY r.person, r.clip_id
                ON CONFLICT (person, clip_id) DO UPDATE
                SET viewing = excluded.viewing, ordering = excluded.ordering, position = excluded.position,
                    reported_at = excluded.reported_at
                WHERE (excluded.viewing, excluded.ordering) > (positions.viewing, positions.ordering)""")
                .params(array("text", places, Place::person), array("uuid", places, Place::clip),
                        array("bigint", places, p -> positions.get(p).viewing()),
                        array("bigint", places, p -> positions.get(p).order()),
                        array("float8", places, p -> positions.get(p).seconds()),
                        array("timestamptz", places, p -> Timestamp.from(positions.get(p).reportedAt())))
                .update();
    }

    /** What is there for these places. */
    Map<Place, Position> find(List<Place> places) {
        var found = new HashMap<Place, Position>();
        jdbc.sql("SELECT " + COLUMNS + " FROM positions p JOIN unnest(?, ?) AS r (person, clip_id) USING (person, clip_id)")
                .params(array("text", places, Place::person), array("uuid", places, Place::clip))
                .query((row, n) -> found.put(place(row), position(row, n))).list();
        return found;
    }

    /**
     * Where this person may want to go on: the latest positions worth it, and the latest of all, because Redis may know
     * better by now about one that looks finished here.
     */
    Map<Place, Position> recent(String person, int most) {
        var found = new HashMap<Place, Position>();
        jdbc.sql("""
                (SELECT %1$s FROM positions p JOIN clips c ON c.id = p.clip_id
                 WHERE p.person = ? AND p.position BETWEEN 3 AND c.length_seconds - 5 ORDER BY p.reported_at DESC LIMIT ?)
                UNION
                (SELECT %1$s FROM positions p WHERE p.person = ? ORDER BY p.reported_at DESC LIMIT ?)""".formatted(COLUMNS))
                .params(person, most, person, 2 * most)
                .query((row, n) -> found.put(place(row), position(row, n))).list();
        return found;
    }

    int forgetOld(int most) {
        return jdbc.sql("""
                DELETE FROM positions WHERE (person, clip_id) IN (
                    SELECT person, clip_id FROM positions WHERE reported_at < now() - interval '1 year'
                    LIMIT ? FOR UPDATE SKIP LOCKED)""").param(most).update();
    }

    private static Place place(ResultSet row) throws SQLException {
        return new Place(row.getString("person"), row.getObject("clip_id", UUID.class));
    }

    private static Position position(ResultSet row, int number) throws SQLException {
        return new Position(row.getLong("viewing"), row.getLong("ordering"), row.getDouble("position"),
                row.getTimestamp("reported_at").toInstant());
    }

    private static SqlArrayValue array(String type, List<Place> places, Function<Place, Object> value) {
        return new SqlArrayValue(type, places.stream().map(value).toArray());
    }
}
