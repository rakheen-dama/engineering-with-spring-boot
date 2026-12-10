package com.engineeringwithspringboot.apigateway.backend;

import tools.jackson.databind.json.JsonMapper;

/** One shared mapper for the stand-ins. */
public final class Json {

    public static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Json() {
    }

    public static String write(Object value) {
        return MAPPER.writeValueAsString(value);
    }
}
