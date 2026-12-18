package com.engineeringwithspringboot.showcase.digitalwallet.funding;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.Assert;

/** What each value is for is said in funding-service.yaml. */
@ConfigurationProperties("funding")
public record FundingProperties(Wallet wallet, Network network, Webhook webhook, Settle settle, Books books) {

    public record Wallet(URI url, String token, Duration connectTimeout, Duration accountTimeout,
                         Duration postingTimeout, Duration totalsTimeout) {
    }

    public record Network(URI url, String token, Duration connectTimeout, Duration linkTimeout, Duration chargeTimeout,
                          Duration payoutTimeout, Duration lookupTimeout) {
    }

    public record Webhook(String secret, Duration tolerance, Duration retention) {

        public Webhook {
            Assert.hasText(secret, "funding.webhook.secret must be set");
        }
    }

    public record Settle(Duration pollInterval, int workers, Duration firstCheck, Duration checkBase, Duration checkMax,
                         Duration giveUpAfter) {
    }

    public record Books(Duration firstAfter, Duration interval, int page, Duration recheckAfter, Duration limit) {
    }
}
