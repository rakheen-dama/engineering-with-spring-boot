package com.engineeringwithspringboot.apigateway.clientip;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param allowedNetworks the only networks the admin API answers (the office)
 * @param trustedProxies  how many proxies the operator runs in front of the gateway (nginx: one)
 */
@ConfigurationProperties("ewsb.admin")
public record AdminProperties(@DefaultValue("10.0.0.0/8") List<String> allowedNetworks,
                              @DefaultValue("1") int trustedProxies) {
}
