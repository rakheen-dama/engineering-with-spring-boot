package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param publishableKey      names the shop at Copperbell; also given to the card fields in the browser
 * @param secretKey           signs the shop's requests to Copperbell
 * @param copperbellUrl       Copperbell's API as this server reaches it
 * @param copperbellPublicUrl the same as the customer's browser reaches it: where the card fields come from
 * @param webhookUrl          the shop's webhook receiver as Copperbell reaches it
 * @param timeout             the deadline of a whole call to Copperbell
 * @param signatureTolerance  how old a webhook's signature may be
 * @param registrationRetry   how often registering the webhook endpoint is tried until it works
 * @param price               of one mug, in minor units of {@code currency}
 */
@ConfigurationProperties("shop")
public record ShopProperties(String publishableKey, String secretKey, URI copperbellUrl, URI copperbellPublicUrl,
                             URI webhookUrl, Duration connectTimeout, Duration timeout, Duration signatureTolerance,
                             Duration registrationRetry, long price, String currency) {
}
