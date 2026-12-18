package com.engineeringwithspringboot.showcase.paymentsystem.vault.logging;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.OutputStreamAppender;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The second wall: no code here logs a card number, and if some day some does, the log shows {@code [card number]}. Wraps
 * the encoder of every appender before the first request is taken, whichever log format is configured.
 */
@Component
class LogMasking {

    LogMasking() {
        int masked = 0;
        for (var logger : ((LoggerContext) LoggerFactory.getILoggerFactory()).getLoggerList()) {
            for (var appenders = logger.iteratorForAppenders(); appenders.hasNext(); ) {
                masked += mask(appenders.next());
            }
        }
        if (masked == 0) {
            throw new IllegalStateException("no log appender to mask card numbers in");
        }
    }

    private static int mask(Appender<ILoggingEvent> appender) {
        if (!(appender instanceof OutputStreamAppender<ILoggingEvent> output)) {
            throw new IllegalStateException("can't mask card numbers in log appender " + appender.getName());
        }
        if (!(output.getEncoder() instanceof MaskingEncoder)) {
            var encoder = new MaskingEncoder<>(output.getEncoder());
            encoder.setContext(output.getContext());
            encoder.start();
            output.setEncoder(encoder);
        }
        return 1;
    }
}
