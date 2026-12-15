package com.engineeringwithspringboot.webhooks.subscriptions;

import com.engineeringwithspringboot.webhooks.subscriptions.egress.Egress;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param rotation        episode 9b: {@code immediate} ❌ (the old secret stops signing at once) or {@code overlap}
 * @param rotationOverlap how long the old secret keeps signing next to the new one ({@code overlap})
 * @param egress          episode 10: {@code registration-check} ❌ (the URL is checked once, as text) or
 *                        {@code connect-time} (every connection's resolved address is checked)
 * @param allowedHosts    hosts exempt from the egress checks: the demo's stand-in customer, which lives on the
 *                        provider's own network in compose. A real deployment has none.
 * @param handshakeTimeout connect and read timeout of the challenge request
 * @param topic           the endpoint-change topic (compacted)
 */
@ConfigurationProperties("subscriptions")
public record SubscriptionProperties(String rotation, Duration rotationOverlap, Egress egress,
                                     List<String> allowedHosts, Duration handshakeTimeout, String topic) {

    public boolean overlapOnRotation() {
        return "overlap".equals(rotation);
    }

    public SubscriptionProperties {
        egress = egress == null ? Egress.CONNECT_TIME : egress;
    }

    public boolean checkAtConnect() {
        return egress == Egress.CONNECT_TIME;
    }
}
