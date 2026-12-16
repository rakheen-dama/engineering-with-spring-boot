package com.engineeringwithspringboot.paymentsystem.payments.merchant;

/** A merchant and its two keys: the publishable key names it, the secret key proves it. */
public record Merchant(String id, String name, String publishableKey, String secretKey) {
}
