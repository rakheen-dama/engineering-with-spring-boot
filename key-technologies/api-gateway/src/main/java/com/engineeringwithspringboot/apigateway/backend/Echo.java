package com.engineeringwithspringboot.apigateway.backend;

import java.util.LinkedHashMap;
import java.util.function.Function;

/** The default stand-in: says which service answered and which user it was told about. */
record Echo(String service) implements Function<Received, Reply> {

    @Override
    public Reply apply(Received request) {
        var body = new LinkedHashMap<String, Object>();
        body.put("service", service);
        body.put("method", request.method());
        body.put("path", request.path());
        body.put("userId", request.header("X-User-Id").stream().findFirst().orElse(null));
        return Reply.json(request.method().equals("POST") ? 201 : 200, Json.write(body));
    }
}
