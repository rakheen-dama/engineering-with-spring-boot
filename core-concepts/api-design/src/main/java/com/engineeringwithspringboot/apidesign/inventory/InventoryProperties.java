package com.engineeringwithspringboot.apidesign.inventory;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the booking side finds the inventory service over HTTP, and the API key it presents (both transports). */
@ConfigurationProperties("ewsb.inventory")
public record InventoryProperties(String httpBase, String apiKey) {
}
