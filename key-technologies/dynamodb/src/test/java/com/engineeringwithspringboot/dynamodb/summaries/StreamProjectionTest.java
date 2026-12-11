package com.engineeringwithspringboot.dynamodb.summaries;

import static org.assertj.core.api.Assertions.assertThat;

class StreamProjectionTest extends ChatLogContractTest {

    @Override
    protected String strategy() {
        return "stream";
    }

    @Override
    protected void replayed(StreamProjector.Stats before, StreamProjector.Stats after) {
        assertThat(after.restarts() - before.restarts()).as("projector restarts during the test").isEqualTo(1);
        assertThat(after.replaysRefused() - before.replaysRefused())
                .as("records read again and refused by the last_seq condition").isGreaterThanOrEqualTo(1);
    }
}
