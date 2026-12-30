package com.engineeringwithspringboot.showcase.uber.city.people;

import com.engineeringwithspringboot.showcase.uber.city.people.Person.Role;
import java.util.List;

/** The people the switcher shows (contracts/README.md, "The people"). */
public final class People {

    public static final List<Person> ALL = List.of(
            new Person("ada", "Ada", Role.RIDER, null, null),
            new Person("ben", "Ben", Role.RIDER, null, null),
            new Person("cas", "Cas", Role.RIDER, null, null),
            new Person("dee", "Dee", Role.DRIVER, "Blue Toyota Corolla", "KRB 104"),
            new Person("eli", "Eli", Role.DRIVER, "White VW Polo", "KRB 217"),
            new Person("finn", "Finn", Role.DRIVER, "Red Kia Rio", "KRB 388"),
            new Person("gwen", "Gwen", Role.DISPATCHER, null, null));

    private People() {
    }
}
