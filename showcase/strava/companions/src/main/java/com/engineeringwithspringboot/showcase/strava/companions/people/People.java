package com.engineeringwithspringboot.showcase.strava.companions.people;

import static com.engineeringwithspringboot.showcase.strava.companions.recording.Type.RIDE;
import static com.engineeringwithspringboot.showcase.strava.companions.recording.Type.RUN;

import java.util.List;

/** The people of the demo (contracts/README.md, "The people"). */
public final class People {

    public static final List<Person> ALL = List.of(
            new Person("ada", "Ada", "GB", RIDE, false),
            new Person("ben", "Ben", "GB", RUN, false),
            new Person("cleo", "Cleo", "KE", RUN, false),
            new Person("dunja", "Dunja", "GB", RUN, true),
            new Person("emil", "Emil", "NO", RIDE, true),
            new Person("farah", "Farah", "ZA", RUN, true),
            new Person("goran", "Goran", "NO", RIDE, true),
            new Person("hana", "Hana", "ZA", RUN, true));

    /** Who says yes about whom. Two are friends once both have; goran only asks. */
    record Yes(String from, String about) {
    }

    static final List<Yes> YESES = List.of(
            new Yes("ada", "ben"), new Yes("ben", "ada"),
            new Yes("ada", "dunja"), new Yes("dunja", "ada"),
            new Yes("ada", "emil"), new Yes("emil", "ada"),
            new Yes("ben", "dunja"), new Yes("dunja", "ben"),
            new Yes("ben", "goran"), new Yes("goran", "ben"),
            new Yes("cleo", "hana"), new Yes("hana", "cleo"),
            new Yes("goran", "ada"));

    private People() {
    }
}
