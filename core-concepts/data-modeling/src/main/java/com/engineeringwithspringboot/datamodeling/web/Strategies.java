package com.engineeringwithspringboot.datamodeling.web;

import java.util.Map;
import java.util.TreeSet;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Looks up the option named by {@code ?strategy=}; an unknown name is a 400 that lists the known ones. */
public final class Strategies {

    private Strategies() {
    }

    public static <T> T pick(Map<String, T> options, String name) {
        var option = options.get(name);
        if (option == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "unknown strategy '%s', expected one of %s".formatted(name, new TreeSet<>(options.keySet())));
        }
        return option;
    }
}
