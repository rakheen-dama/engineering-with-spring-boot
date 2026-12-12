package com.engineeringwithspringboot.cassandra.jobs;

public record Job(String queueId, String jobId, String payload) {
}
