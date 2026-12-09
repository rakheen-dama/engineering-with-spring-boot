package com.engineeringwithspringboot.flink.clicks;

import org.apache.flink.api.common.serialization.DeserializationSchema;
import org.apache.flink.api.common.serialization.SerializationSchema;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import tools.jackson.databind.json.JsonMapper;

/** A click on the wire is JSON. */
public final class ClickSchema implements DeserializationSchema<Click>, SerializationSchema<Click> {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public Click deserialize(byte[] message) {
        return JSON.readValue(message, Click.class);
    }

    @Override
    public byte[] serialize(Click click) {
        return JSON.writeValueAsBytes(click);
    }

    @Override
    public boolean isEndOfStream(Click click) {
        return false;
    }

    @Override
    public TypeInformation<Click> getProducedType() {
        return TypeInformation.of(Click.class);
    }
}
