package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused.Code;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What the gateway says is what contracts/README.md promises, word for word. */
class ErrorTextsTest {

    @ParameterizedTest
    @EnumSource(Code.class)
    void areTheContracts(Code code) throws IOException {
        assertThat(Files.readString(Path.of("../contracts/README.md")).lines()
                .filter(line -> line.startsWith("| `" + code.key() + "` | " + code.status().value() + " |")))
                .singleElement().asString().contains("| " + code.text());
    }
}
