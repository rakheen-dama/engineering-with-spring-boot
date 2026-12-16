package com.engineeringwithspringboot.paymentsystem.payments;

import com.engineeringwithspringboot.paymentsystem.payments.audit.AuditTable;
import com.engineeringwithspringboot.paymentsystem.payments.audit.AuditTrail;
import com.engineeringwithspringboot.paymentsystem.payments.charge.ChargeFlow;
import com.engineeringwithspringboot.paymentsystem.payments.charge.ChargeHooks;
import com.engineeringwithspringboot.paymentsystem.payments.charge.ChargeStart;
import com.engineeringwithspringboot.paymentsystem.payments.charge.Charges;
import com.engineeringwithspringboot.paymentsystem.payments.charge.CheckThenAct;
import com.engineeringwithspringboot.paymentsystem.payments.charge.ConditionalStart;
import com.engineeringwithspringboot.paymentsystem.payments.charge.IdempotencyKeys;
import com.engineeringwithspringboot.paymentsystem.payments.charge.InTransaction;
import com.engineeringwithspringboot.paymentsystem.payments.charge.RecordThenCall;
import com.engineeringwithspringboot.paymentsystem.payments.charge.TimeoutPolicy;
import com.engineeringwithspringboot.paymentsystem.payments.charge.VaultClient;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Payments;
import com.engineeringwithspringboot.paymentsystem.payments.notify.InRequestNotifier;
import com.engineeringwithspringboot.paymentsystem.payments.notify.Notifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

/** The episodes' options, each a {@code payments.*} property choosing one implementation. */
@Configuration
class Options {

    @Bean
    @ConditionalOnMissingBean
    ChargeHooks chargeHooks() {
        return new ChargeHooks() { };
    }

    @Bean
    AuditTrail auditTrail(PaymentsProperties properties, JdbcClient jdbc) {
        return switch (properties.audit()) {
            case AUDIT_TABLE -> new AuditTable(jdbc);
            case CDC -> (intent, entity, id, status) -> { };   // the WAL has it already
        };
    }

    @Bean
    ChargeStart chargeStart(PaymentsProperties properties, Payments payments, IdempotencyKeys keys, ChargeHooks hooks) {
        return switch (properties.idempotency()) {
            case CHECK_THEN_ACT -> new CheckThenAct(payments, hooks);
            case KEY -> new ConditionalStart(payments, keys, hooks);
        };
    }

    @Bean
    TimeoutPolicy timeoutPolicy(PaymentsProperties properties, VaultClient vault) {
        return switch (properties.onTimeout()) {
            case FAIL -> new TimeoutPolicy.Fail();
            case INQUIRE -> new TimeoutPolicy.Inquire();
            case REVERSE -> new TimeoutPolicy.Reverse(vault);
        };
    }

    @Bean
    ChargeFlow chargeFlow(PaymentsProperties properties, TransactionTemplate transactions, ChargeStart start,
                          VaultClient vault, TimeoutPolicy timeouts, Charges charges, ChargeHooks hooks) {
        return switch (properties.networkCall()) {
            case IN_TRANSACTION -> new InTransaction(transactions, start, vault, timeouts, charges, hooks);
            case RECORD_THEN_CALL -> new RecordThenCall(transactions, start, vault, timeouts, charges, hooks);
        };
    }

    @Bean
    Notifier notifier(PaymentsProperties properties, RestClient.Builder builder) {
        return switch (properties.notifications()) {
            case IN_REQUEST -> new InRequestNotifier(builder, properties);
            case STREAM -> new Notifier.Stream();
        };
    }
}
