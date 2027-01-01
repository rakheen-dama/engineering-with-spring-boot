package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The one clock that windows, marks and publications go by. */
@Configuration
class ClockConfig {

    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }
}
