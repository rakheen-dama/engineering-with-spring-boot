package com.engineeringwithspringboot.showcase.uber.ride.people;

import com.engineeringwithspringboot.showcase.uber.ride.people.Person.Car;
import com.engineeringwithspringboot.showcase.uber.ride.support.InvalidInput;
import com.engineeringwithspringboot.showcase.uber.ride.support.Transactions;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Who is who. */
@Component
public class People {

    private final JdbcClient db;
    private final Transactions transactions;

    People(JdbcClient db, Transactions transactions) {
        this.db = db;
        this.transactions = transactions;
    }

    public Optional<Person> find(String id) {
        return db.sql("SELECT id, name, car, plate FROM people WHERE id = ?").param(id).query(People::map).optional();
    }

    /** Whether somebody is a rider or a driver is settled the first time. A driver gets their row in drivers with it. */
    Person introduce(String id, String givenName, String givenCar, String givenPlate) {
        var name = text("name", givenName, 40);
        if ((givenCar == null) != (givenPlate == null)) {
            throw new InvalidInput(givenCar == null ? "car" : "plate", "is required: a driver has both, a rider neither");
        }
        var car = givenCar == null ? null : text("car", givenCar, 40);
        var plate = givenPlate == null ? null : text("plate", givenPlate, 12);
        return transactions.run(() -> {
            var person = db.sql("""
                            INSERT INTO people AS p (id, name, car, plate) VALUES (?, ?, ?, ?)
                            ON CONFLICT (id) DO UPDATE SET name = excluded.name, car = excluded.car, plate = excluded.plate
                                WHERE (p.car IS NULL) = (excluded.car IS NULL)
                            RETURNING id, name, car, plate""")
                    .params(id, name, car, plate).query(People::map).optional()
                    .orElseThrow(() -> new InvalidInput("car", "can't be added or left out later: riders stay riders, drivers drivers"));
            if (person.drives()) {
                db.sql("INSERT INTO drivers (driver_id) VALUES (?) ON CONFLICT DO NOTHING").param(id).update();
            }
            return person;
        });
    }

    private static String text(String field, String given, int longest) {
        var text = given.strip();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > longest) {
            throw new InvalidInput(field, "must have 1 to " + longest + " characters");
        }
        // Half a character can't be stored, and one that turns the direction garbles the page around the name.
        if (text.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE
                || c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069)) {
            throw new InvalidInput(field, "must not contain control characters");
        }
        return text;
    }

    private static Person map(ResultSet row, int n) throws SQLException {
        var car = row.getString("car");
        return new Person(row.getString("id"), row.getString("name"), car == null ? null : new Car(car, row.getString("plate")));
    }
}
