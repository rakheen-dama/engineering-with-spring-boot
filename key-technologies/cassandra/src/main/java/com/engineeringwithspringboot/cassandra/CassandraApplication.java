package com.engineeringwithspringboot.cassandra;

import java.time.InstantSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class CassandraApplication {

    public static void main(String[] args) {
        SpringApplication.run(CassandraApplication.class, args);
    }

    /** The clock episodes read the time from. Tests replace it to put many writes in one millisecond. */
    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }
}
