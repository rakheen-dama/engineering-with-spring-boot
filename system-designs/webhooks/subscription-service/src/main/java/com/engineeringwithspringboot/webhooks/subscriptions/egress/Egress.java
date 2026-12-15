package com.engineeringwithspringboot.webhooks.subscriptions.egress;

/**
 * Episode 10: where customer URLs are checked. An enum, not a string, so that a misspelt value stops the service at
 * startup instead of quietly turning the check off; when it is not set, the safe option.
 */
public enum Egress {

    /** ❌ The URL's text is checked when it is registered, and never again. */
    REGISTRATION_CHECK,

    /** ✅ Every connection's resolved address is checked at the moment of connecting. */
    CONNECT_TIME
}
