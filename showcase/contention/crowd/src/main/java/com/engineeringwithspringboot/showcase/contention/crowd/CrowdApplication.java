package com.engineeringwithspringboot.showcase.contention.crowd;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The demo crowd. NOT part of the product: it plays the hundreds of people who press Buy in the same second, through
 * the same public API a browser uses, and reports what each of them was told. Runs are kept in memory only.
 */
@SpringBootApplication
public class CrowdApplication {

    public static void main(String[] args) {
        SpringApplication.run(CrowdApplication.class, args);
    }
}
