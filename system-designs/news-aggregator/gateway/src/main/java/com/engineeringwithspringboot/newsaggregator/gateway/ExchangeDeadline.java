package com.engineeringwithspringboot.newsaggregator.gateway;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.hc.client5.http.classic.ExecChain;
import org.apache.hc.client5.http.classic.ExecChainHandler;
import org.apache.hc.core5.concurrent.Cancellable;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpException;
import org.springframework.stereotype.Component;

/**
 * The most that sending a request and getting the first of its answer may take ({@code gateway.exchange-timeout}). The
 * read timeout only runs while the gateway waits for an answer; a service that takes the connection and then reads
 * nothing would keep it writing, and its caller waiting, for ever. Much longer than the read timeout: a body is passed on
 * as fast as the caller sends it, and that may be a phone with a bad network.
 */
@Component
class ExchangeDeadline implements ExecChainHandler, AutoCloseable {

    private final Duration most;
    private final ScheduledExecutorService alarms = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("exchange-deadline").daemon().factory());

    ExchangeDeadline(GatewayProperties properties) {
        this.most = properties.exchangeTimeout();
    }

    @Override
    public ClassicHttpResponse execute(ClassicHttpRequest request, ExecChain.Scope scope, ExecChain chain)
            throws IOException, HttpException {
        var late = new AtomicBoolean();
        var alarm = alarms.schedule(() -> {
            late.set(true);
            if (scope.originalRequest instanceof Cancellable exchange) {
                exchange.cancel();                           // closes the connection, which ends the write
            }
        }, most.toMillis(), TimeUnit.MILLISECONDS);
        try {
            return chain.proceed(request, scope);
        } catch (IOException e) {
            if (late.get()) {
                var timeout = new SocketTimeoutException("no answer within " + most);
                timeout.initCause(e);
                throw timeout;
            }
            throw e;
        } finally {
            alarm.cancel(false);
        }
    }

    @Override
    public void close() {
        alarms.shutdownNow();
    }
}
