package com.engineeringwithspringboot.showcase.youtube.video.people;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** {@code bench} is a maker's; a learner has none. */
public record Person(String id, String name, Role role, Bench bench) {

    public enum Role { maker, learner }

    @JsonIgnore
    public boolean isMaker() {
        return role == Role.maker;
    }
}
