package com.engineeringwithspringboot.showcase.scalingreads.visitors;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The demo visitors. NOT part of the product: they play the crowd that opens a product's page in the same second, through
 * the same public API a browser uses, and report what each of them was told. Runs are kept in memory only.
 */
@SpringBootApplication
public class VisitorsApplication {

    public static void main(String[] args) {
        SpringApplication.run(VisitorsApplication.class, args);
    }
}
