package com.engineeringwithspringboot.showcase.scalingreads.app.changes;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import com.engineeringwithspringboot.showcase.scalingreads.app.ThistlewickApplication;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.RedisGate;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;

/** Found by J7: a new instance took readers before it had looked at Redis, and didn't store what the first rebuilt. */
class FirstReaderTest {

    @Test
    void aNewInstanceUsesTheCacheFromItsVeryFirstReader() {
        var open = new ArrayList<Boolean>();
        ApplicationListener<WebServerInitializedEvent> whenReadersCanCome = event ->
                open.add(event.getApplicationContext().getBeanProvider(RedisGate.class).getObject().isOpen());
        var properties = Stores.shared().properties().entrySet().stream().map(p -> "--" + p.getKey() + "=" + p.getValue())
                .toArray(String[]::new);
        try (var app = new SpringApplicationBuilder(ThistlewickApplication.class).listeners(whenReadersCanCome).run(properties)) {
            assertThat(app.isRunning()).isTrue();
            assertThat(open).as("for each port").isNotEmpty().allMatch(Boolean::booleanValue);
        }
    }
}
