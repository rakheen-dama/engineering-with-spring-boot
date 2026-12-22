package com.engineeringwithspringboot.showcase.strava.companions.people;

import com.engineeringwithspringboot.showcase.strava.companions.recording.Type;

/** @param companion whether this service plays their phone; the others are the visitor's to be */
public record Person(String id, String name, String country, Type sport, boolean companion) {
}
