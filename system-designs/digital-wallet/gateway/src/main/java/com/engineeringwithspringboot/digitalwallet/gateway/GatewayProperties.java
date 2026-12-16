package com.engineeringwithspringboot.digitalwallet.gateway;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("gateway")
public record GatewayProperties(Services services) {

    public record Services(URI wallet, URI funding, URI notification) {
    }
}
