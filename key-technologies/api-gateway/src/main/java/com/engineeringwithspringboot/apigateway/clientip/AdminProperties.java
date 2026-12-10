package com.engineeringwithspringboot.apigateway.clientip;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param allowedNetworks the only networks the admin API answers (the office)
 * @param trustedProxies  how many proxies the operator runs in front of the gateway (nginx: one)
 * @param proxyNetworks   where those proxies connect from. {@code X-Forwarded-For} is read only on a
 *                        connection from one of these; on any other the TCP peer is the client. nginx in
 *                        compose (Docker Desktop) and in tests (Testcontainers' tunnel) arrives from loopback;
 *                        on Linux, add the Docker bridge's gateway
 */
@ConfigurationProperties("ewsb.admin")
public record AdminProperties(@DefaultValue("10.0.0.0/8") List<String> allowedNetworks,
                              @DefaultValue("1") int trustedProxies,
                              @DefaultValue("127.0.0.1/32") List<String> proxyNetworks) {
}
