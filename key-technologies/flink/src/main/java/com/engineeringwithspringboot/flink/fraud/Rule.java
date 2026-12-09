package com.engineeringwithspringboot.flink.fraud;

/** Episode 9b: a rule the fraud team can change while the job runs. Payments above it count as large. */
public record Rule(double largePayment) {

    static final double DEFAULT_LARGE_PAYMENT = 1000;
}
