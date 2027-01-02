package com.engineeringwithspringboot.showcase.instagram.follow.support;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Predicate;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;

/**
 * Stands between the service and its stores, in tests only: the SDK finds it through src/test/resources. A test watches calls, holds one
 * at a latch, or lets one fail, without the product knowing.
 */
public final class Calls implements ExecutionInterceptor {

    private static final List<Watch> WATCHES = new CopyOnWriteArrayList<>();

    /** Until it is closed. */
    public static final class Watch implements AutoCloseable {

        private final Predicate<SdkRequest> which;
        private final Consumer<SdkRequest> before;
        private final Consumer<SdkRequest> after;
        private final List<SdkRequest> seen = new CopyOnWriteArrayList<>();

        private Watch(Predicate<SdkRequest> which, Consumer<SdkRequest> before, Consumer<SdkRequest> after) {
            this.which = which;
            this.before = before;
            this.after = after;
            WATCHES.add(this);
        }

        public List<SdkRequest> seen() {
            return List.copyOf(seen);
        }

        @Override
        public void close() {
            WATCHES.remove(this);
        }
    }

    public static Watch watch(Predicate<SdkRequest> which) {
        return new Watch(which, call -> { }, call -> { });
    }

    /** What it throws is what the service gets instead of an answer. */
    public static Watch before(Predicate<SdkRequest> which, Consumer<SdkRequest> what) {
        return new Watch(which, what, call -> { });
    }

    /** The store has done it, and the service doesn't know yet. */
    public static Watch after(Predicate<SdkRequest> which, Consumer<SdkRequest> what) {
        return new Watch(which, call -> { }, what);
    }

    @Override
    public void beforeExecution(Context.BeforeExecution call, ExecutionAttributes attributes) {
        for (var watch : WATCHES) {
            if (watch.which.test(call.request())) {
                watch.seen.add(call.request());
                watch.before.accept(call.request());
            }
        }
    }

    @Override
    public void afterExecution(Context.AfterExecution call, ExecutionAttributes attributes) {
        for (var watch : WATCHES) {
            if (watch.which.test(call.request())) {
                watch.after.accept(call.request());
            }
        }
    }
}
