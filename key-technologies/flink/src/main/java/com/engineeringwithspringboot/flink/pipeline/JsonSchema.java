package com.engineeringwithspringboot.flink.pipeline;

import org.apache.flink.api.common.serialization.DeserializationSchema;
import org.apache.flink.api.common.serialization.SerializationSchema;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import tools.jackson.databind.json.JsonMapper;

/** JSON on Kafka for any record type. */
public final class JsonSchema<T> implements DeserializationSchema<T>, SerializationSchema<T> {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Class<T> type;

    public JsonSchema(Class<T> type) {
        this.type = type;
    }

    @Override
    public T deserialize(byte[] message) {
        return JSON.readValue(message, type);
    }

    @Override
    public byte[] serialize(T value) {
        return JSON.writeValueAsBytes(value);
    }

    @Override
    public boolean isEndOfStream(T value) {
        return false;
    }

    @Override
    public TypeInformation<T> getProducedType() {
        return TypeInformation.of(type);
    }
}
