package com.engineeringwithspringboot.flink.clicks;

import org.apache.flink.api.common.serialization.DeserializationSchema;
import org.apache.flink.api.common.serialization.SerializationSchema;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import tools.jackson.databind.json.JsonMapper;

/**
 * A click on the wire is JSON. A record that is not a click (or a null value) becomes {@code null},
 * which the Kafka source skips: one bad record must not fail the job, restore, and fail again forever.
 */
public final class ClickSchema implements DeserializationSchema<Click>, SerializationSchema<Click> {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public Click deserialize(byte[] message) {
        if (message == null) return null;
        try {
            return JSON.readValue(message, Click.class);
        } catch (tools.jackson.core.JacksonException notAClick) {
            return null;
        }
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
