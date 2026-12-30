package com.engineeringwithspringboot.showcase.uber.matching.support;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The push provider, and the drivers behind it, who look at an offer once however often it is pushed. */
public final class PushStub extends Stub {

    public enum Phone { ACCEPT, DECLINE, SILENT }

    private final RideStub rides;
    private final Map<String, Phone> phones = new ConcurrentHashMap<>();
    private final Set<UUID> shown = ConcurrentHashMap.newKeySet();
    private volatile Duration thinks = Duration.ofMillis(200);
    private volatile Duration slow = Duration.ZERO;
    private volatile boolean refuses;
    private volatile CountDownLatch gate = new CountDownLatch(0);

    PushStub(RideStub rides) {
        super(World.TOKEN_CITY);
        this.rides = rides;
    }

    public void phone(String driver, Phone phone) {
        phones.put(driver, phone);
    }

    /** 503 for everybody. */
    public void refuses(boolean yes) {
        refuses = yes;
    }

    /** It takes a push only after so long. */
    public void slow(Duration by) {
        slow = by;
    }

    /** Pushes wait until the latch is open. */
    public void hold(CountDownLatch until) {
        gate = until;
    }

    @Override
    Reply answer(Call call) throws InterruptedException {
        if (refuses) {
            return Reply.problem(503, "push-refused");
        }
        gate.await(30, TimeUnit.SECONDS);
        Thread.sleep(slow);
        var offerId = UUID.fromString(call.body().required("offerId").asString());
        var phone = phones.getOrDefault(call.path().substring("/push/".length()), Phone.SILENT);
        if (phone != Phone.SILENT && shown.add(offerId)) {
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(thinks);
                } catch (InterruptedException e) {
                    return;
                }
                if (phone == Phone.ACCEPT) {
                    rides.accept(offerId);
                } else {
                    rides.decline(offerId);
                }
            });
        }
        return new Reply(202, null);
    }
}
