package com.engineeringwithspringboot.multistep.support;

/** Everything the order process does to the outside world: forward steps and their undos. */
public enum Action {
    CHARGE, RESERVE, LABEL, EMAIL,
    REFUND, RELEASE, VOID_LABEL
}
