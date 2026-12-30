package com.engineeringwithspringboot.showcase.uber.city;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.city.support.CityTest;
import org.junit.jupiter.api.Test;

/** It needs nobody: ready by itself, and nobody without a token gets anywhere. */
class StartTest extends CityTest {

    @Test
    void byItself() {
        assertThat(alive()).isTrue();
        assertThat(ready()).isTrue();
    }
}
