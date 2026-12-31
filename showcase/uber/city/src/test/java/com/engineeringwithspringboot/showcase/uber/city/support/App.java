package com.engineeringwithspringboot.showcase.uber.city.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.city.CityApplication;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/** A city of a test's own, against its {@link FakeKerbline}. On 127.0.0.1 only, or another process may have its port there. */
public final class App implements AutoCloseable {

    public final ConfigurableApplicationContext context;
    public final Api api;

    public App(String kerbline, String... more) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--server.address=127.0.0.1", "--management.server.address=127.0.0.1",
                "--management.tracing.export.enabled=false", "--LOG_FORMAT=",
                "--DEMO=true", "--KERBLINE_URL=" + kerbline, "--GATEWAY_TO_CITY_TOKEN=" + CityTest.GATEWAY,
                "--RIDE_TO_CITY_TOKEN=" + CityTest.RIDE, "--MATCHING_TO_CITY_TOKEN=" + CityTest.MATCHING));
        for (var setting : more) {
            settings.removeIf(usual -> usual.startsWith(setting.substring(0, setting.indexOf('=') + 1)));
            settings.add(setting);
        }
        context = new SpringApplicationBuilder(CityApplication.class).properties("spring.config.name=" + CityApplication.CONFIG_NAME)
                .run(settings.toArray(String[]::new));
        api = new Api(context.getEnvironment().getRequiredProperty("local.server.port", Integer.class));
    }

    public App ready() {
        await("the city is ready").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(50)).until(() -> city().get("ready").asBoolean());
        return this;
    }

    public JsonNode city() {
        return api.get("gwen", "/api/city").body();
    }

    public Api.Reply sendDrivers(int count, int silentPercent, int rideSeconds) {
        return api.post("gwen", "/api/city/drivers", """
                {"count": %d, "around": {"lat": -26.2041, "lng": 28.0473}, "radiusMetres": 1000, "silentPercent": %d, "rideSeconds": %d}"""
                .formatted(count, silentPercent, rideSeconds));
    }

    /** As matching-service does, after it has made an offer. */
    public Api.Reply push(String driver, String offerId) {
        return api.send("POST", CityTest.MATCHING, null, "/push/" + driver, "{\"offerId\":\"" + offerId + "\",\"expiresAt\":\"2026-12-30T09:00:13.250Z\"}");
    }

    @Override
    public void close() {
        context.close();
    }
}
