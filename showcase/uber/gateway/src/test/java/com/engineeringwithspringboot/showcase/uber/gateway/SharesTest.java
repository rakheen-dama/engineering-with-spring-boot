package com.engineeringwithspringboot.showcase.uber.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** The limits as shipped: when every service is frozen at once, the page still gets an answer. */
class SharesTest {

    private static final int SERVICES = 3;      // those a route leads to: ride-, location-service and the city

    @Test
    void allServicesTogetherCannotHoldEveryPlace() throws IOException {
        var shipped = new StandardEnvironment();
        shipped.getPropertySources().forEach(source -> shipped.getPropertySources().remove(source.getName()));
        new YamlPropertySourceLoader().load("gateway", new ClassPathResource("gateway.yaml"))
                .forEach(shipped.getPropertySources()::addLast);

        int places = shipped.getRequiredProperty("api.max-concurrent-requests", Integer.class);
        int share = shipped.getRequiredProperty("api.max-requests-per-service", Integer.class);

        assertThat(places - SERVICES * share).as("places left for the page").isGreaterThanOrEqualTo(20);
    }
}
