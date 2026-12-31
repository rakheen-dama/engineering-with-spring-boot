package com.engineeringwithspringboot.showcase.uber.ride.people;

import java.util.Objects;

/** Somebody. With a car a driver, without one a rider; nobody is both. */
public record Person(String id, String name, Car driver) {

    public record Car(String car, String plate) {

        public Car {
            Objects.requireNonNull(car);
            Objects.requireNonNull(plate);
        }
    }

    public boolean drives() {
        return driver != null;
    }
}
