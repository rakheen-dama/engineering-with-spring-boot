package com.engineeringwithspringboot.dynamodb.views;

import com.engineeringwithspringboot.dynamodb.support.Read;

/** Episode 7: count views of a video. A viral video gets thousands of views a second. */
public interface ViewCounter {

    /** Which partition key the write landed on, and the write units DynamoDB charged for it. */
    record Counted(String partitionKey, double capacity) {
    }

    Counted view(String videoId);

    Read<Long> count(String videoId);
}
