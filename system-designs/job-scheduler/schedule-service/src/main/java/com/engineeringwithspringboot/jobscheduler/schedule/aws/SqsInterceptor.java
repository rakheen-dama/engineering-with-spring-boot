package com.engineeringwithspringboot.jobscheduler.schedule.aws;

import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;

/** Sees every request to SQS and its answer. The system tests have one, to count messages and to make sending fail. */
public interface SqsInterceptor extends ExecutionInterceptor {
}
