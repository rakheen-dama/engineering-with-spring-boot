package com.engineeringwithspringboot.dynamodb.web;

import com.engineeringwithspringboot.dynamodb.support.Read;
import org.springframework.http.ResponseEntity;

/**
 * Every endpoint reports what DynamoDB charged in response headers, so the k6 scripts can add it up:
 * {@code X-Consumed-Capacity} (capacity units) and, for reads, {@code X-Scanned-Count}.
 */
public final class CostHeaders {

    public static <T> ResponseEntity<T> read(Read<T> read) {
        return ResponseEntity.ok()
                .header("X-Consumed-Capacity", Double.toString(read.capacity()))
                .header("X-Scanned-Count", Integer.toString(read.scanned()))
                .body(read.value());
    }

    public static <T> ResponseEntity<T> write(double capacity, T body) {
        return ResponseEntity.ok().header("X-Consumed-Capacity", Double.toString(capacity)).body(body);
    }

    private CostHeaders() {
    }
}
