package com.engineeringwithspringboot.dynamodb;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * DynamoDB's item size for items made of string attributes: the UTF-8 bytes of every attribute name plus
 * every value. ("Item sizes for tables" in the DynamoDB developer guide.) Tests use it to predict the
 * capacity units DynamoDB will report.
 */
public final class ItemSize {

    public static int bytes(Map<String, AttributeValue> item) {
        int total = 0;
        for (var entry : item.entrySet()) {
            if (entry.getValue().s() == null) throw new IllegalArgumentException("strings only: " + entry.getKey());
            total += utf8(entry.getKey()) + utf8(entry.getValue().s());
        }
        return total;
    }

    /** Writes are charged per 1 KB, rounded up. */
    public static double writeUnits(int bytes) {
        return Math.ceil(bytes / 1024.0);
    }

    /** Reads are charged per 4 KB, rounded up: one unit strongly consistent, half a unit eventually consistent. */
    public static double eventualReadUnits(int bytes) {
        return Math.ceil(bytes / 4096.0) / 2;
    }

    private static int utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private ItemSize() {
    }
}
