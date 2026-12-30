package com.engineeringwithspringboot.showcase.uber.ride.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.ride.support.Contract;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import java.util.HashMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** An error has a code for everything, the contract's text, and nothing of what was sent. */
@ExtendWith(OutputCaptureExtension.class)
class ErrorsTest extends RideTest {

    @Test
    void theCodesAreTheContracts() {
        var listed = new HashMap<String, String>();
        Pattern.compile("^\\| `([a-z-]+)` \\| ([45]\\d\\d) \\| [^|]+ \\| ([^|]+) \\|", Pattern.MULTILINE)
                .matcher(Contract.read("README.md")).results().forEach(m -> listed.put(m.group(1), m.group(2) + " " + m.group(3)));
        for (var code : Code.values()) {
            assertThat(listed.get(code.key())).as(code.key()).startsWith(code.status().value() + " " + code.text());
        }
    }

    @Test
    void everythingHasACode(CapturedOutput output) {
        var ada = rider();
        isProblem(api.get(ada, "/api/no-such-thing"), 404, "not-found");
        isProblem(api.send("DELETE", GATEWAY, ada, "/api/me", null), 405, "method-not-allowed");
        isProblem(api.send("PUT", GATEWAY, ada, "/api/me", null, "Content-Type", "text/plain"), 415, "unsupported-media-type");
        isInvalid(api.put(ada, "/api/me", "{\"name\": "), "body");
        isInvalid(api.put(ada, "/api/me", "null"), "body");
        var refused = api.get(ada, "/api/rides?limit=somebodys-secret");
        isInvalid(refused, "limit");
        assertThat(refused.body().toString()).doesNotContain("somebodys-secret", "/api/rides");
        assertThat(output.getAll()).doesNotContain("somebodys-secret", "unexpected error");
    }
}
