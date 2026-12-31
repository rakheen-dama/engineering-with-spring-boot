package com.engineeringwithspringboot.showcase.uber.gateway;

import jakarta.servlet.ServletRequest;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.hc.client5.http.classic.ExecChain;
import org.apache.hc.client5.http.classic.ExecChainHandler;
import org.apache.hc.core5.concurrent.Cancellable;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpException;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The most that sending a request and getting the first of its answer may take ({@code gateway.exchange-timeout}). The
 * read timeout only runs while the gateway waits for an answer; a service that takes the connection and then reads
 * nothing would keep it writing, and its caller waiting, for ever. Much longer than the read timeout: a body is passed
 * on as fast as the caller sends it, and that may be a phone with a bad network.
 */
@Component
public class ExchangeDeadline implements ExecChainHandler, AutoCloseable {

    private enum End { ANSWERED, LATE }

    private static final String EXCHANGE = ExchangeDeadline.class.getName() + ".exchange";
    private static final String GIVEN_UP = ExchangeDeadline.class.getName() + ".givenUp";

    private final Duration most;
    private final ScheduledThreadPoolExecutor alarms = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().name("exchange-deadline").daemon().factory());

    ExchangeDeadline(GatewayProperties properties) {
        this.most = properties.exchangeTimeout();
        alarms.setRemoveOnCancelPolicy(true);       // else the alarm of every answered request stays until its time
    }

    @Override
    public ClassicHttpResponse execute(ClassicHttpRequest request, ExecChain.Scope scope, ExecChain chain)
            throws IOException, HttpException {
        var end = new AtomicReference<End>();                // whichever comes first; the other one then does nothing
        var alarm = alarms.schedule(() -> {
            if (end.compareAndSet(null, End.LATE) && scope.originalRequest instanceof Cancellable exchange) {
                exchange.cancel();                           // closes the connection, which ends the write
            }
        }, most.toMillis(), TimeUnit.MILLISECONDS);
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes current) {
            current.getRequest().setAttribute(EXCHANGE, scope.originalRequest);
        }
        try {
            var answer = chain.proceed(request, scope);
            if (!end.compareAndSet(null, End.ANSWERED)) {
                answer.close();                              // its connection is being closed: the rest won't come
                throw new SocketTimeoutException("the answer came after " + most);
            }
            return answer;
        } catch (IOException e) {
            if (end.get() == End.LATE && !(e instanceof SocketTimeoutException)) {
                var timeout = new SocketTimeoutException("no answer within " + most);
                timeout.initCause(e);
                throw timeout;
            }
            throw e;
        } finally {
            alarm.cancel(false);
        }
    }

    /**
     * Ends the exchange this request began, if it isn't through: the connection is closed without reading the rest, which may
     * never end. One whose answer was read to its end has gone back to the pool, and is left alone.
     */
    public static void giveUp(ServletRequest request) {
        if (request.getAttribute(EXCHANGE) instanceof Cancellable exchange) {
            request.setAttribute(GIVEN_UP, true);
            exchange.cancel();
        }
    }

    /** Whether it was this side that ended the exchange. */
    public static boolean gaveUp(ServletRequest request) {
        return request.getAttribute(GIVEN_UP) != null;
    }

    @Override
    public void close() {
        alarms.shutdownNow();
    }
}
