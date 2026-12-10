package com.engineeringwithspringboot.apigateway.backend;

import java.net.URI;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param start whether this app runs the stand-in backends itself (false: another gateway instance does,
 *              and {@code uris} says where they are)
 * @param ports     the port of each stand-in under bootRun
 * @param freePorts ignore {@code ports} and let the OS pick free ones (tests)
 * @param uris      where the stand-ins are when {@code start} is false
 */
@ConfigurationProperties("ewsb.backends")
public record BackendProperties(@DefaultValue("true") boolean start, Map<String, Integer> ports, boolean freePorts,
                                Map<String, URI> uris) {

    public int port(String name) {
        return freePorts ? 0 : ports.getOrDefault(name, 0);
    }

    public BackendProperties {
        ports = ports == null ? Map.of() : ports;
        uris = uris == null ? Map.of() : uris;
    }
}
