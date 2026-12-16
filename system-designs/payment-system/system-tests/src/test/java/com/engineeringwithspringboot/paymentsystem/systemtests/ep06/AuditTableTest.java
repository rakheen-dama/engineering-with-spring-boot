package com.engineeringwithspringboot.paymentsystem.systemtests.ep06;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Http;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Tag;

/**
 * ❌ payment-service writes an audit row next to each change it makes. The operator's UPDATE isn't payment-service's
 * code, so the cancellation never reaches the history.
 */
@Tag("known-broken")
class AuditTableTest extends AuditContract {

    @Override
    protected String option() {
        return "audit-table";
    }

    @Override
    protected List<String> history(String intentId) {
        var entries = Http.get(system.uri(Service.PAYMENTS).resolve("/internal/audit/" + intentId)).ok();
        return StreamSupport.stream(entries.spliterator(), false)
                .map(e -> e.path("entity").asString() + ":" + e.path("status").asString()).toList();
    }
}
