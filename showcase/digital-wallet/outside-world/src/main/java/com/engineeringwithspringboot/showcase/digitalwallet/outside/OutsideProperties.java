package com.engineeringwithspringboot.showcase.digitalwallet.outside;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

@ConfigurationProperties("outside")
public record OutsideProperties(Network network, Events events, Crowd crowd) {

    /**
     * @param settleAfter how long a charge or payout is under way
     * @param quietHold   how long a call waits for nothing while the network is quiet
     * @param quietHolds  calls held at once, at most; one more is told at once that there is no answer
     */
    public record Network(Duration settleAfter, Duration settleEvery, Duration quietHold, int quietHolds) {
    }

    /** @param attempts of one event, the first included */
    public record Events(URI url, String secret, Duration timeout, int attempts, Duration backoff, Duration maxBackoff,
                         Duration sendEvery, int atOnce) {
    }

    /**
     * @param topUp       cents each customer tops up before a rush ({@code float} in the config)
     * @param lookTimeout for reading the ledger's side of a run while somebody waits for the answer
     * @param giveUpAfter how long a payment is sent again without an answer, and how long preparing a rush may take
     * @param traceShare  of the payments, how many are traced: 0 to 1
     */
    public record Crowd(URI url, int customers, @Name("float") long topUp,
                        int topUpsAtOnce, Duration rushFor, int backAndForthTimes, int backAndForthAtOnce,
                        Duration callTimeout, Duration lookTimeout, Duration retryEvery, Duration giveUpAfter,
                        double traceShare) {
    }
}
