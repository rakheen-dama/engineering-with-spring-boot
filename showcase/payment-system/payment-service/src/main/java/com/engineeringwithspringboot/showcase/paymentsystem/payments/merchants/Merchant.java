package com.engineeringwithspringboot.showcase.paymentsystem.payments.merchants;

/** Without its secret key, which only {@link Merchants#signingKey} and onboarding hand out. */
public record Merchant(String id, String name, String publishableKey) {
}
