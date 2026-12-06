package com.engineeringwithspringboot.contention.support;

/** Named places where a demo can simulate the process dying. */
public enum FailurePoint {
    /** Episode 7: after the first write of a confirm, before the second. */
    CONFIRM_BETWEEN_WRITES
}
