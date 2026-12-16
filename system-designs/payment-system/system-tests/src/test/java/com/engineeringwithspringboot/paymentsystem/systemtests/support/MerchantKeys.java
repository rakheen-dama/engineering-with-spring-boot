package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.util.UUID;

/** A merchant's account and keys, as payment-service issues them. */
public record MerchantKeys(String id, String publishableKey, String secretKey) {

    static MerchantKeys demo(int system) {
        var suffix = UUID.randomUUID().toString().replace("-", "");
        return new MerchantKeys("m_demo_s" + system, "pk_test_" + suffix, "sk_test_" + suffix + suffix.substring(0, 8));
    }
}
