package com.engineeringwithspringboot.apigateway.validation;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * @param apiKeys the keys the gateway accepts in {@code X-Api-Key}
 * @param maxBody the largest request body the gateway lets through
 */
@ConfigurationProperties("ewsb.edge")
public record EdgeProperties(@DefaultValue({"demo-key-1", "demo-key-2"}) Set<String> apiKeys,
                             @DefaultValue("1KB") DataSize maxBody) {
}
