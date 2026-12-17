package com.engineeringwithspringboot.showcase.webhooks.merchant;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * How a hook misbehaves on purpose. The first rule that matches a webhook's type and has uses left decides:
 * {@code fail} answers {@code status} (with {@code Retry-After} if set); {@code hold} waits until released (a slow
 * server), then answers {@code status} if set, or processes the webhook.
 *
 * @param type       null for every type
 * @param times      uses left; null for always
 * @param retryAfter seconds, sent as {@code Retry-After} with a failure
 */
public record Rule(@Pattern(regexp = "order\\.(created|paid|shipped)") String type,
                   @NotNull @Pattern(regexp = "fail|hold") String action,
                   @Min(200) @Max(599) Integer status,
                   @Min(1) @Max(1000) Integer times,
                   @Min(0) @Max(3600) Integer retryAfter) {

    Rule used() {
        return times == null ? this : new Rule(type, action, status, times - 1, retryAfter);
    }

    boolean matches(String eventType) {
        return (type == null || type.equals(eventType)) && (times == null || times > 0);
    }
}
