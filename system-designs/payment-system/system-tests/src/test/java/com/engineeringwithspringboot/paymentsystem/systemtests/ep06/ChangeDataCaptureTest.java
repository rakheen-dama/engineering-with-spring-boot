package com.engineeringwithspringboot.paymentsystem.systemtests.ep06;

import java.util.List;
import java.util.stream.StreamSupport;

/**
 * Debezium reads every committed change from the write-ahead log, whoever made it; reconciliation-service keeps them
 * as the history, in WAL order. The merchant reads it through the gateway.
 */
class ChangeDataCaptureTest extends AuditContract {

    @Override
    protected String option() {
        return "cdc";
    }

    @Override
    protected List<String> history(String intentId) {
        var response = api.history(intentId);
        if (response.status() == 404) {
            return List.of();
        }
        return StreamSupport.stream(response.ok().spliterator(), false)
                .map(e -> e.path("entity").asString() + ":" + e.path("status").asString()).toList();
    }
}
