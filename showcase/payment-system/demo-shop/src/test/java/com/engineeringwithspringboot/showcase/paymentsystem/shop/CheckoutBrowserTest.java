package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The checkout page in a real browser. Needs {@code npm ci} in {@code qa/} and its browser:
 * {@code BROWSER_TESTS=true ./gradlew -p showcase :payment-system:demo-shop:test --tests '*BrowserTest'}.
 */
@EnabledIfEnvironmentVariable(named = "BROWSER_TESTS", matches = "true")
class CheckoutBrowserTest extends ShopTest {

    @DynamicPropertySource
    static void cardFields(DynamicPropertyRegistry registry) {
        registry.add("COPPERBELL_PUBLIC_URL", COPPERBELL::url);
    }

    @Test
    void thePageSaysWhatIsKnownAndChargesOnce(@TempDir Path folder) throws Exception {
        var log = folder.resolve("output");
        var script = new ProcessBuilder("node", Path.of("src/test/browser/checkout.mjs").toAbsolutePath().toString(),
                Path.of("../qa").toAbsolutePath().normalize().toString(), "http://127.0.0.1:" + port, COPPERBELL.url())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean ended;
        try {
            ended = script.waitFor(60, TimeUnit.SECONDS);
        } finally {
            script.descendants().forEach(ProcessHandle::destroyForcibly);       // the browser
            script.destroyForcibly();
        }
        var output = Files.readString(log);
        assertThat(ended).as("ended within a minute: " + output).isTrue();
        assertThat(script.exitValue()).as(output).isZero();
    }
}
