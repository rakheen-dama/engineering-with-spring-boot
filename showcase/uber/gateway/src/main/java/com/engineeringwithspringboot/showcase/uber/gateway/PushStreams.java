package com.engineeringwithspringboot.showcase.uber.gateway;

import com.engineeringwithspringboot.showcase.uber.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.uber.gateway.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.gateway.web.RequestLimit;
import com.engineeringwithspringboot.showcase.uber.gateway.web.SlowPhones;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * The drivers' phones that are listening for pushes: answers that go on for ten minutes. They have places of their own
 * ({@code api.max-push-streams}), outside the gateway's and the service's, so any number of them leaves all of those to everybody
 * else; and no limit on a whole answer's time. What ends one: the city, the phone, 5 s without a byte (the read timeout), or
 * this gateway's stop, which would otherwise wait for them until it was killed.
 */
@Component
class PushStreams {

    private final Semaphore places;
    private final Set<HttpServletRequest> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closing;

    PushStreams(@Value("${api.max-push-streams}") int most) {
        this.places = new Semaphore(most);
    }

    /** The push route's step before it forwards anything, in place of a service's share. */
    Function<ServerRequest, ServerRequest> placeAt(String service) {
        return request -> {
            if (closing || !places.tryAcquire()) {
                throw new Refused(Code.BUSY).with("service", service);
            }
            var phone = request.servletRequest();
            open.add(phone);
            ServiceShare.whenOver(phone, () -> {
                open.remove(phone);
                places.release();
            });
            RequestLimit.giveBack(phone);
            SlowPhones.isAStream(phone);
            return request;
        };
    }

    @EventListener(ContextClosedEvent.class)
    void close() {
        closing = true;
        open.forEach(ExchangeDeadline::giveUp);
    }
}
