package com.engineeringwithspringboot.flink.sinks;

import com.engineeringwithspringboot.flink.pipeline.WindowCount;
import org.apache.flink.api.common.serialization.SerializationSchema;
import tools.jackson.databind.json.JsonMapper;

/** A window result on a Kafka topic is JSON. */
public final class WindowCountSchema implements SerializationSchema<WindowCount> {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public byte[] serialize(WindowCount count) {
        return JSON.writeValueAsBytes(count);
    }

    public static WindowCount parse(byte[] json) {
        return JSON.readValue(json, WindowCount.class);
    }
}
