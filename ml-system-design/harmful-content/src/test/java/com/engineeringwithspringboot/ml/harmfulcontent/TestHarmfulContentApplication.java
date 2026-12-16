package com.engineeringwithspringboot.ml.harmfulcontent;

import org.springframework.boot.SpringApplication;

/** bootRun against a Testcontainers Redis instead of compose.yaml. */
public class TestHarmfulContentApplication {

    public static void main(String[] args) {
        SpringApplication.from(HarmfulContentApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
