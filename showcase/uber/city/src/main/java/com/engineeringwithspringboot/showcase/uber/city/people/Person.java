package com.engineeringwithspringboot.showcase.uber.city.people;

/** @param car null, and the plate too, for everybody who isn't a driver */
public record Person(String id, String name, Role role, String car, String plate) {

    public enum Role { RIDER, DRIVER, DISPATCHER }
}
