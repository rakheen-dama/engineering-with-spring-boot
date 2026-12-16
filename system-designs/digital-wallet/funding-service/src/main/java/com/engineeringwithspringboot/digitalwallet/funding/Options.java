package com.engineeringwithspringboot.digitalwallet.funding;

import com.engineeringwithspringboot.digitalwallet.funding.cashout.CashOutFlow;
import com.engineeringwithspringboot.digitalwallet.funding.cashout.CompensateOnTimeout;
import com.engineeringwithspringboot.digitalwallet.funding.cashout.PayoutFirst;
import com.engineeringwithspringboot.digitalwallet.funding.cashout.Payouts;
import com.engineeringwithspringboot.digitalwallet.funding.cashout.SettleUnknown;
import com.engineeringwithspringboot.digitalwallet.funding.clients.NetworkClient;
import com.engineeringwithspringboot.digitalwallet.funding.webhook.ChargeIdDedupe;
import com.engineeringwithspringboot.digitalwallet.funding.webhook.EventDedupe;
import com.engineeringwithspringboot.digitalwallet.funding.webhook.EventIdDedupe;
import com.engineeringwithspringboot.digitalwallet.funding.webhook.NaiveEvents;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each episode's option, chosen by a {@code funding.*} property (FundingProperties). */
@Configuration
class Options {

    @Bean
    EventDedupe eventDedupe(FundingProperties p, JdbcClient db) {
        return switch (p.webhooks()) {
            case NAIVE -> new NaiveEvents();
            case EVENT_ID -> new EventIdDedupe(db);
            case CHARGE_ID -> new ChargeIdDedupe(db);
        };
    }

    @Bean
    CashOutFlow cashOutFlow(FundingProperties p, Payouts payouts, NetworkClient network, Hooks hooks) {
        return switch (p.cashOut()) {
            case PAYOUT_FIRST -> new PayoutFirst(payouts, network, hooks);
            case COMPENSATE_ON_TIMEOUT -> new CompensateOnTimeout(payouts, network, hooks);
            case SETTLE_UNKNOWN -> new SettleUnknown(payouts, network, hooks);
        };
    }
}
