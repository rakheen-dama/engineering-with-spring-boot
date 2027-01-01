package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.OutageLog;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What counting and publishing need: the shards and Kafka. */
@Configuration(proxyBeanMethods = false)
class Needs {

    @Bean
    OutageLog outageLog(Shards shards, LoansTopic topic) {
        return new OutageLog(() -> {
            var away = shards.unanswered();
            try {
                topic.describe();
            } catch (RuntimeException e) {
                away.put("Kafka", e);
            }
            return away;
        });
    }
}
