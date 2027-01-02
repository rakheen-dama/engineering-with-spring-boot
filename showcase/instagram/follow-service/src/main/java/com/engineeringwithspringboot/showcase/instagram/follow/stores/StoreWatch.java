package com.engineeringwithspringboot.showcase.instagram.follow.stores;

import com.engineeringwithspringboot.showcase.instagram.follow.support.OutageLog;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.exception.SdkServiceException;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;

/** Sees every call to one store, whoever makes it: one line in the log when the store goes, and one when it is back. */
public final class StoreWatch implements ExecutionInterceptor {

    private final OutageLog outages;

    StoreWatch(String store) {
        this.outages = new OutageLog(LoggerFactory.getLogger(StoreWatch.class), store);
    }

    /** Whether it couldn't answer, rather than answering no: then the same call is worth another try later. */
    public static boolean away(Throwable e) {
        return switch (e) {
            case AbortedException interrupted -> false;
            case SdkClientException noAnswer -> true;
            case SdkServiceException answer -> answer.statusCode() >= 500 || answer.isThrottlingException();
            default -> false;
        };
    }

    @Override
    public void afterExecution(Context.AfterExecution call, ExecutionAttributes attributes) {
        outages.answered();
    }

    @Override
    public void onExecutionFailure(Context.FailedExecution call, ExecutionAttributes attributes) {
        if (away(call.exception())) {
            outages.failed(call.exception());
        } else if (call.exception() instanceof SdkServiceException) {
            outages.answered();                                      // a no is an answer
        }
    }
}
