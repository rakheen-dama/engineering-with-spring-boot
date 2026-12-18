package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients;

import org.springframework.web.client.RestClientResponseException;

/**
 * A service couldn't be reached, didn't answer in time, or answered something unusable: what was asked may or may not
 * have happened. The message is safe to show and to store.
 */
public class NoAnswer extends RuntimeException {

    private final String code;

    NoAnswer(String service, String code, Exception cause) {
        super(service + (cause instanceof RestClientResponseException answer
                ? " answered " + answer.getStatusCode().value() : " did not answer"), cause);
        this.code = code;
    }

    /** As the error of a failed settlement run. */
    public String code() {
        return code;
    }
}
