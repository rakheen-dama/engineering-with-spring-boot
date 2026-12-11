package com.engineeringwithspringboot.cassandra.support;

import com.datastax.oss.driver.api.core.addresstranslation.AddressTranslator;
import com.datastax.oss.driver.api.core.config.DriverOption;
import com.datastax.oss.driver.api.core.context.DriverContext;
import java.net.InetSocketAddress;
import java.util.Map;

/**
 * Docker NAT, tests only. Every node announces {@code 127.0.0.1:9043..9045}, but Testcontainers publishes those
 * ports on random host ports. The driver passes each address it learns from {@code system.peers_v2} through
 * here; the map ({@link #PORTS}, "9044" → "localhost:61234") comes from the driver config. compose.yaml publishes
 * the ports 1:1, so bootRun needs none of this.
 */
public class PortMapTranslator implements AddressTranslator {

    public static final DriverOption PORTS = () -> "ewsb.port-map";

    private final Map<String, String> ports;

    public PortMapTranslator(DriverContext context) {
        this.ports = context.getConfig().getDefaultProfile().getStringMap(PORTS);
    }

    @Override
    public InetSocketAddress translate(InetSocketAddress address) {
        var mapped = ports.get(Integer.toString(address.getPort()));
        if (mapped == null || !address.getAddress().isLoopbackAddress()) return address;
        int colon = mapped.lastIndexOf(':');
        return new InetSocketAddress(mapped.substring(0, colon), Integer.parseInt(mapped.substring(colon + 1)));
    }

    @Override
    public void close() {
    }
}
