package com.engineeringwithspringboot.showcase.strava.activity.routes;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * A route as it is stored. It is unpacked while it is written into the answer, number by number, so an answer of 2 MB takes no
 * more memory than its few hundred packed KB.
 */
@JsonSerialize(using = PackedRoute.Unpacking.class)
public record PackedRoute(byte[] data) {

    static final class Unpacking extends StdSerializer<PackedRoute> {

        Unpacking() {
            super(PackedRoute.class);
        }

        @Override
        public void serialize(PackedRoute route, JsonGenerator json, SerializationContext context) {
            try (var in = new RouteCodec.Reader(route.data())) {
                json.writeStartObject();
                for (var column : new String[] {"lat", "lon", "at"}) {
                    json.writeArrayPropertyStart(column);
                    in.startColumn();
                    for (int i = 0; i < in.size(); i++) {
                        if (column.equals("at")) {
                            json.writeNumber(in.time());
                        } else {
                            json.writeNumber(in.degrees());
                        }
                    }
                    json.writeEndArray();
                }
                json.writeEndObject();
            }
        }
    }
}
