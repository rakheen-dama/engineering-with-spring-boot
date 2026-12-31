package com.engineeringwithspringboot.showcase.topk.loancounter.windows;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class WindowConfig {

    @Bean
    NetworkTime networkTime(CounterProperties properties) {
        return new NetworkTime(properties.timeZone());
    }
}
