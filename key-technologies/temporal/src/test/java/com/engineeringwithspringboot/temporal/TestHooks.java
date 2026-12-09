package com.engineeringwithspringboot.temporal;

import com.engineeringwithspringboot.temporal.orders.StepHook;
import com.engineeringwithspringboot.temporal.payments.ChargeHook;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** The fault seams, as beans. Each is inert until a test arms it. */
@TestConfiguration(proxyBeanMethods = false)
public class TestHooks {

    @Bean
    HoldStep holdStep() {
        return new HoldStep();
    }

    @Bean
    StallFirstCharge stallFirstCharge() {
        return new StallFirstCharge();
    }

    /**
     * Episode 3: the first attempt to charge an armed order commits, then stalls past the activity's
     * 2 s start-to-close timeout before reporting back. A test-only knob, never in production code.
     */
    public static class StallFirstCharge implements ChargeHook {

        private final java.util.Set<String> armed = java.util.concurrent.ConcurrentHashMap.newKeySet();

        public void arm(String orderId) {
            armed.add(orderId);
        }

        @Override
        public void afterCommit(String orderId, int attempt) {
            if (attempt != 1 || !armed.remove(orderId)) return;
            try {
                Thread.sleep(4_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Episode 1: holds one step of one order until released, so the test can kill the worker mid-order. */
    public static class HoldStep implements StepHook {

        private volatile String orderId;
        private volatile String step;
        private volatile CountDownLatch reached = new CountDownLatch(1);
        private volatile CountDownLatch release = new CountDownLatch(1);

        public void arm(String orderId, String step) {
            this.reached = new CountDownLatch(1);
            this.release = new CountDownLatch(1);
            this.orderId = orderId;
            this.step = step;
        }

        /** Blocks until the armed step has started on a worker. */
        public void awaitReached() throws InterruptedException {
            if (!reached.await(30, TimeUnit.SECONDS)) throw new AssertionError("step " + step + " never started");
        }

        public void disarm() {
            orderId = null;
            release.countDown();
        }

        @Override
        public void before(String orderId, String step) {
            if (!orderId.equals(this.orderId) || !step.equals(this.step)) return;
            reached.countDown();
            try {
                release.await(); // interrupted when the worker is shut down
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("worker shut down mid-step", e);
            }
        }
    }
}
