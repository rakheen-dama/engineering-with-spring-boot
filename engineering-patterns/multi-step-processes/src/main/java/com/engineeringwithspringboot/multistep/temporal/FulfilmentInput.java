package com.engineeringwithspringboot.multistep.temporal;

/** Workflow input. Kept small on purpose: an id to look things up by, not the whole order (history stores every input). */
public record FulfilmentInput(long orderId, boolean pickRequired, long pickDeadlineMillis) {
}
