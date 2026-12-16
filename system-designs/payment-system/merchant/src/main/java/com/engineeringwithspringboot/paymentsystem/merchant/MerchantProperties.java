package com.engineeringwithspringboot.paymentsystem.merchant;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param gatewayUrl       the payment system's API, as this server reaches it
 * @param publicGatewayUrl the same, as the customer's browser reaches it (the card iframe loads from there)
 * @param publicUrl        this shop, as webhook-service reaches it (for the webhook endpoint it registers)
 * @param auth             how this server authenticates: {@code api-key} | {@code signed} (match the gateway's)
 * @param checkout         episode 3: {@code merchant-server} ❌ | {@code hosted-fields} | {@code encrypted-fields}
 */
@ConfigurationProperties("merchant")
public record MerchantProperties(URI gatewayUrl, URI publicGatewayUrl, URI publicUrl, String publishableKey,
                                 String secretKey, Auth auth, Checkout checkout, boolean registerWebhooks,
                                 long price, String currency) {

    public enum Auth { API_KEY, SIGNED }

    public enum Checkout { MERCHANT_SERVER, HOSTED_FIELDS, ENCRYPTED_FIELDS }
}
